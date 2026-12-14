package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.provider.RequestBuilder;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent.PlanItem;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent.Unbuilt;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Derives the fixed work items from the frozen execution context in plan order (execute-translation-runs, design
 * D3). Categories are disjoint and cover every scheduled plan item exactly once: one {@code DISPATCH} item per
 * provider request listing all plan positions it covers, one {@code APPLY} item per {@code MEMORY} row, one
 * {@code OVERSIZED} or {@code BLOCKED} item per unbuilt provider row, and one {@code UNMATCHED} item per
 * memory-only route. Derivation reads only the immutable context, never the plan or a provider.
 */
public final class WorkItemDeriver {

    /** One work item with the sorted scheduled plan positions it covers. */
    public record Membership(int workItemPosition, WorkItemKind kind, String targetId,
            List<Integer> planPositions) {

        public Membership {
            planPositions = List.copyOf(planPositions);
        }
    }

    /** Plan-item accounting by category; scheduled equals the sum of the five disjoint categories. */
    public record Accounting(int scheduledPlanItems, int workItemCount,
            Map<WorkItemKind, Integer> scheduledByKind, Map<WorkItemKind, Integer> workItemsByKind) {

        public Accounting {
            scheduledByKind = Map.copyOf(new EnumMap<>(scheduledByKind));
            workItemsByKind = Map.copyOf(new EnumMap<>(workItemsByKind));
        }

        public int scheduled(WorkItemKind kind) {
            return scheduledByKind.getOrDefault(kind, 0);
        }

        public boolean reconciles() {
            int sum = 0;
            for (WorkItemKind kind : WorkItemKind.values()) {
                sum += scheduled(kind);
            }
            return sum == scheduledPlanItems;
        }
    }

    /** The immutable work items, their plan-item membership and the complete accounting. */
    public record Derived(List<WorkItem> items, List<Membership> memberships, Accounting accounting) {

        public Derived {
            items = List.copyOf(items);
            memberships = List.copyOf(memberships);
        }

        public List<Integer> planPositions(int workItemPosition) {
            return memberships.stream().filter(m -> m.workItemPosition() == workItemPosition).findFirst()
                    .map(Membership::planPositions).orElseThrow();
        }
    }

    private record Candidate(WorkItemKind kind, String targetId, List<Integer> positions, int order) {
    }

    private WorkItemDeriver() {
    }

    public static Derived derive(ExecutionContextContent context) {
        List<Candidate> candidates = new ArrayList<>();
        Set<Integer> covered = new HashSet<>();
        for (ProviderRequest request : context.requests()) {
            List<Integer> positions = new ArrayList<>();
            for (RequestItem item : request.items()) {
                positions.addAll(item.planPositions());
            }
            positions = positions.stream().distinct().sorted().toList();
            addCandidate(candidates, covered, WorkItemKind.DISPATCH, request.requestId(), positions);
        }
        for (Unbuilt entry : context.unbuilt()) {
            WorkItemKind kind = RequestBuilder.OVERSIZED.equals(entry.reason()) ? WorkItemKind.OVERSIZED
                    : WorkItemKind.BLOCKED;
            for (int position : entry.positions()) {
                PlanItem item = requirePlanItem(context, position);
                addCandidate(candidates, covered, kind, item.rowKey(), List.of(position));
            }
        }
        for (PlanItem item : context.planItems()) {
            if (item.route() == Route.MEMORY) {
                addCandidate(candidates, covered, WorkItemKind.APPLY, item.effectiveInputId(),
                        List.of(item.position()));
            } else if (item.route() == Route.UNMATCHED) {
                addCandidate(candidates, covered, WorkItemKind.UNMATCHED, item.rowKey(),
                        List.of(item.position()));
            }
        }
        candidates.sort(Comparator.comparingInt(Candidate::order));
        verifyComplete(context, covered);
        return build(candidates, context.planItems().size());
    }

    private static void addCandidate(List<Candidate> candidates, Set<Integer> covered, WorkItemKind kind,
            String targetId, List<Integer> positions) {
        if (positions.isEmpty()) {
            throw new IllegalArgumentException("a work item must cover at least one plan item");
        }
        for (int position : positions) {
            if (!covered.add(position)) {
                throw new IllegalArgumentException("plan item " + position + " is mapped to more than one work item");
            }
        }
        candidates.add(new Candidate(kind, targetId, positions, positions.stream().mapToInt(Integer::intValue)
                .min().orElseThrow()));
    }

    private static PlanItem requirePlanItem(ExecutionContextContent context, int position) {
        return context.planItem(position).orElseThrow(() -> new IllegalArgumentException(
                "unknown plan item position " + position));
    }

    private static void verifyComplete(ExecutionContextContent context, Set<Integer> covered) {
        for (PlanItem item : context.planItems()) {
            if (!covered.contains(item.position())) {
                throw new IllegalArgumentException("scheduled plan item " + item.position()
                        + " is not covered by any work item");
            }
        }
        if (covered.size() != context.planItems().size()) {
            throw new IllegalArgumentException("work item categories do not cover the scheduled plan exactly once");
        }
    }

    private static Derived build(List<Candidate> candidates, int scheduled) {
        List<WorkItem> items = new ArrayList<>(candidates.size());
        List<Membership> memberships = new ArrayList<>(candidates.size());
        Map<WorkItemKind, Integer> scheduledByKind = emptyCounts();
        Map<WorkItemKind, Integer> workItemsByKind = emptyCounts();
        for (int i = 0; i < candidates.size(); i++) {
            Candidate candidate = candidates.get(i);
            Membership membership = new Membership(i + 1, candidate.kind(), candidate.targetId(),
                    candidate.positions());
            items.add(new WorkItem(i + 1, candidate.kind(), candidate.targetId(), WorkItemState.PENDING));
            memberships.add(membership);
            scheduledByKind.merge(candidate.kind(), candidate.positions().size(), Integer::sum);
            workItemsByKind.merge(candidate.kind(), 1, Integer::sum);
        }
        Accounting accounting = new Accounting(scheduled, items.size(), scheduledByKind, workItemsByKind);
        if (!accounting.reconciles()) {
            throw new IllegalStateException("work item accounting does not reconcile with scheduled plan items");
        }
        return new Derived(items, memberships, accounting);
    }

    private static Map<WorkItemKind, Integer> emptyCounts() {
        Map<WorkItemKind, Integer> counts = new EnumMap<>(WorkItemKind.class);
        for (WorkItemKind kind : WorkItemKind.values()) {
            counts.put(kind, 0);
        }
        return counts;
    }
}
