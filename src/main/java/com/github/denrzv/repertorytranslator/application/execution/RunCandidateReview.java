package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateOrigin;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent.PlanItem;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import com.github.denrzv.repertorytranslator.domain.quality.QualityCheck;
import com.github.denrzv.repertorytranslator.domain.quality.QualityFlag;
import com.github.denrzv.repertorytranslator.domain.text.TopLevelSegments;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reviews the successful candidates read for one run against the run's frozen execution context and stored
 * SUCCEEDED work items. A structural violation is rejected before any export is written; the review result keeps
 * each candidate paired with its context unit inside the application layer.
 */
public final class RunCandidateReview {

    private static final String CANDIDATE = "candidate ";
    private static final String PLAN_POSITION = "plan position ";
    private static final String WORK_ITEM_POSITION = "work item position ";
    private static final String DOES_NOT_MATCH = " does not match ";
    private static final String THE_RUN = "the run";
    private static final String THE_CONTEXT = "the execution context";
    private static final String SUCCEEDED_PREFIX = "SUCCEEDED ";
    private static final String UNRESOLVED_ROW_KEY = " rowKey does not resolve to exactly one plan item";
    private static final String LIVE_BINDING = " live plan binding ";
    private static final int[] HEADING_LEVELS = {1, 2};

    /** One verified candidate, its context unit, offline quality flags and assembled target path (or null). */
    public record ReviewedCandidate(RunExportService.Candidate candidate, TranslationUnit unit,
            List<QualityFlag> qualityFlags, String targetPath) {

        public ReviewedCandidate {
            Objects.requireNonNull(candidate, "candidate");
            Objects.requireNonNull(unit, "unit");
            Objects.requireNonNull(qualityFlags, "qualityFlags");
            qualityFlags = List.copyOf(qualityFlags);
        }
    }

    /** The status and verified candidates in candidate order. */
    public record Review(RunStatusService.Status status, List<ReviewedCandidate> candidates) {

        public Review {
            Objects.requireNonNull(status, "status");
            candidates = List.copyOf(candidates);
        }
    }

    private final RunQueryStorage storage;
    private final ExecutionContextCodec codec;

    public RunCandidateReview(RunQueryStorage storage, ExecutionContextCodec codec) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    public Review review(Path workspace, long runId) {
        Objects.requireNonNull(workspace, "workspace");
        RunQueries.ExportData data = read(workspace, runId);
        ExecutionContextContent content = decode(data.context());
        verifyContextBinding(data, content);
        WorkItemDeriver.Derived derived = WorkItemDeriver.derive(content);
        SucceededIndex succeeded = succeededMemberships(data.succeededWorkItems(), derived);
        PlanItemIndex planItems = PlanItemIndex.of(content);
        Map<Integer, RunExportService.Candidate> seen = new HashMap<>();
        List<RunExportService.Candidate> candidates = data.candidates();
        List<RunQueries.LivePlanBinding> liveBindings = data.liveBindings();
        List<ReviewedCandidate> reviewed = new ArrayList<>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            RunExportService.Candidate candidate = candidates.get(i);
            PlanItem item = verifyCandidate(candidate, liveBindings.get(i), data, content, planItems, succeeded);
            recordCandidate(seen, candidate, item);
            TranslationUnit unit = item.unit();
            List<QualityFlag> flags = QualityCheck.check(unit.sourceText(), unit.context(), candidate.targetText(),
                    unit.strategy(), item.segmentStrategy());
            reviewed.add(new ReviewedCandidate(candidate, unit, flags, null));
        }
        verifyCompleteness(expectedPositions(succeeded), seen);
        applySegmentPaths(reviewed, planItems);
        applyInconsistentHeadings(reviewed);
        return new Review(data.status(), reviewed);
    }

    private static void applySegmentPaths(List<ReviewedCandidate> reviewed, PlanItemIndex planItems) {
        Map<String, String> targetTexts = new HashMap<>();
        for (ReviewedCandidate entry : reviewed) {
            targetTexts.put(entry.candidate().rowKey(), entry.candidate().targetText());
        }
        Map<String, String> memo = new HashMap<>();
        Set<String> resolved = new HashSet<>();
        Set<String> visiting = new HashSet<>();
        for (int index = 0; index < reviewed.size(); index++) {
            ReviewedCandidate entry = reviewed.get(index);
            PlanItem item = planItems.items().get(entry.candidate().rowKey());
            if (item == null || !item.segmentStrategy()) {
                continue;
            }
            String targetPath = resolveTargetPath(entry.candidate().rowKey(), planItems, targetTexts, memo, resolved,
                    visiting);
            List<QualityFlag> flags = targetPath == null
                    ? withFlag(entry.qualityFlags(), QualityFlag.PATH_INCOMPLETE) : entry.qualityFlags();
            reviewed.set(index, new ReviewedCandidate(entry.candidate(), entry.unit(), flags, targetPath));
        }
    }

    /** Resolves an assembled segment path from successful candidates of the same run, memoized per row key. */
    private static String resolveTargetPath(String rowKey, PlanItemIndex planItems, Map<String, String> targetTexts,
            Map<String, String> memo, Set<String> resolved, Set<String> visiting) {
        if (resolved.contains(rowKey)) {
            return memo.get(rowKey);
        }
        if (!visiting.add(rowKey)) {
            return null;
        }
        PlanItem item = planItems.items().get(rowKey);
        String path = null;
        if (item != null && item.segmentStrategy() && targetTexts.containsKey(rowKey)) {
            String parentKey = item.flatParentRowKey();
            if (parentKey == null) {
                path = targetTexts.get(rowKey);
            } else {
                String parentPath = resolveTargetPath(parentKey, planItems, targetTexts, memo, resolved, visiting);
                if (parentPath != null) {
                    path = parentPath + ", " + targetTexts.get(rowKey);
                }
            }
        }
        visiting.remove(rowKey);
        resolved.add(rowKey);
        memo.put(rowKey, path);
        return path;
    }

    private static void applyInconsistentHeadings(List<ReviewedCandidate> reviewed) {
        Set<Integer> flagged = inconsistentHeadings(reviewed);
        for (int index : flagged) {
            ReviewedCandidate entry = reviewed.get(index);
            reviewed.set(index, new ReviewedCandidate(entry.candidate(), entry.unit(),
                    withFlag(entry.qualityFlags(), QualityFlag.INCONSISTENT_HEADING), entry.targetPath()));
        }
    }

    private static List<QualityFlag> withFlag(List<QualityFlag> flags, QualityFlag flag) {
        EnumSet<QualityFlag> sorted = EnumSet.noneOf(QualityFlag.class);
        sorted.addAll(flags);
        sorted.add(flag);
        return List.copyOf(sorted);
    }

    private static Set<Integer> inconsistentHeadings(List<ReviewedCandidate> reviewed) {
        Set<Integer> flagged = new HashSet<>();
        for (int level : HEADING_LEVELS) {
            collectInconsistent(reviewed, level, flagged);
        }
        return flagged;
    }

    private static void collectInconsistent(List<ReviewedCandidate> reviewed, int level, Set<Integer> flagged) {
        Map<List<String>, List<Integer>> members = new HashMap<>();
        Map<List<String>, Map<String, Integer>> counts = new HashMap<>();
        Map<Integer, String> renderings = new HashMap<>();
        for (int i = 0; i < reviewed.size(); i++) {
            ReviewedCandidate entry = reviewed.get(i);
            if (entry.unit().strategy() != Strategy.FLAT_PATH) {
                continue;
            }
            List<String> source = TopLevelSegments.split(entry.unit().sourceText());
            if (source.size() < level) {
                continue;
            }
            List<String> target = TopLevelSegments.split(entry.candidate().targetText());
            if (target.size() < level) {
                continue;
            }
            List<String> group = List.copyOf(source.subList(0, level));
            String rendering = target.get(level - 1);
            members.computeIfAbsent(group, k -> new ArrayList<>()).add(i);
            counts.computeIfAbsent(group, k -> new HashMap<>()).merge(rendering, 1, Integer::sum);
            renderings.put(i, rendering);
        }
        for (Map.Entry<List<String>, Map<String, Integer>> group : counts.entrySet()) {
            if (group.getValue().size() < 2) {
                continue;
            }
            String majority = majority(group.getValue());
            for (int index : members.get(group.getKey())) {
                if (!renderings.get(index).equals(majority)) {
                    flagged.add(index);
                }
            }
        }
    }

    private static String majority(Map<String, Integer> counts) {
        String best = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            int count = entry.getValue();
            if (best == null || count > bestCount || (count == bestCount && entry.getKey().compareTo(best) < 0)) {
                best = entry.getKey();
                bestCount = count;
            }
        }
        return best;
    }

    private RunQueries.ExportData read(Path workspace, long runId) {
        RunQueries queries = storage.openRunForRead(workspace);
        try (queries) {
            try {
                return queries.exportData(runId)
                        .orElseThrow(() -> new InvalidRequest("unknown run " + runId));
            } catch (IllegalArgumentException e) {
                throw new InputRejected("the stored run data failed validation", e);
            }
        }
    }

    private ExecutionContextContent decode(ExecutionContext context) {
        try {
            return codec.decode(context.contextJson());
        } catch (RuntimeException e) {
            throw new InputRejected("the run execution context cannot be decoded", e);
        }
    }

    private static void verifyContextBinding(RunQueries.ExportData data, ExecutionContextContent content) {
        ExecutionContext context = data.context();
        RunStatusService.Status status = data.status();
        if (content.planId() != context.planId() || !content.planDigest().equals(context.planDigest())) {
            throw new InputRejected("the execution context content does not match its plan binding");
        }
        if (content.planId() != status.planId() || !content.planDigest().equals(status.planDigest())) {
            throw new InputRejected("the execution context is not bound to the run plan");
        }
    }

    private static SucceededIndex succeededMemberships(List<RunQueries.SucceededWorkItem> items,
            WorkItemDeriver.Derived derived) {
        Map<Integer, WorkItemDeriver.Membership> byPosition = new HashMap<>();
        for (WorkItemDeriver.Membership membership : derived.memberships()) {
            byPosition.put(membership.workItemPosition(), membership);
        }
        Map<Integer, WorkItemDeriver.Membership> succeeded = new HashMap<>();
        Map<Integer, Integer> workItemByPlanPosition = new HashMap<>();
        for (RunQueries.SucceededWorkItem item : items) {
            WorkItemDeriver.Membership membership = byPosition.get(item.position());
            if (membership == null) {
                throw new InputRejected(SUCCEEDED_PREFIX + WORK_ITEM_POSITION + item.position()
                        + " has no derived membership");
            }
            if (membership.kind() != item.kind()) {
                throw new InputRejected(SUCCEEDED_PREFIX + WORK_ITEM_POSITION + item.position()
                        + " kind does not match its derived kind");
            }
            succeeded.put(item.position(), membership);
            for (int planPosition : membership.planPositions()) {
                workItemByPlanPosition.put(planPosition, item.position());
            }
        }
        return new SucceededIndex(succeeded, workItemByPlanPosition);
    }

    private static Set<Integer> expectedPositions(SucceededIndex succeeded) {
        Set<Integer> expected = new HashSet<>();
        for (WorkItemDeriver.Membership membership : succeeded.memberships().values()) {
            if (membership.kind() == WorkItemKind.DISPATCH || membership.kind() == WorkItemKind.APPLY) {
                expected.addAll(membership.planPositions());
            }
        }
        return expected;
    }

    private static PlanItem verifyCandidate(RunExportService.Candidate candidate, RunQueries.LivePlanBinding live,
            RunQueries.ExportData data, ExecutionContextContent content, PlanItemIndex planItems,
            SucceededIndex succeeded) {
        verifyRunBinding(candidate, data.status(), content);
        if (!candidate.snapshotRef().equals(content.snapshotRef())) {
            throw binding(candidate.candidateId(), "snapshotRef", THE_CONTEXT);
        }
        if (candidate.nativeId() == null) {
            throw new InputRejected(CANDIDATE + candidate.candidateId() + " has no source row");
        }
        if (candidate.targetText().isBlank()) {
            throw new InputRejected(CANDIDATE + candidate.candidateId() + " has a blank targetText");
        }
        PlanItem item = resolvePlanItem(candidate, planItems);
        verifyPlanItemBinding(candidate, item);
        verifyLivePlanBinding(candidate, live, item);
        WorkItemDeriver.Membership membership = succeeded.memberships().get(candidate.workItemPosition());
        if (membership == null) {
            throw new InputRejected(CANDIDATE + candidate.candidateId() + " " + WORK_ITEM_POSITION
                    + candidate.workItemPosition() + " is not a SUCCEEDED work item");
        }
        if (!succeeded.covers(candidate.workItemPosition(), item.position())) {
            throw new InputRejected(CANDIDATE + candidate.candidateId() + " " + WORK_ITEM_POSITION
                    + candidate.workItemPosition() + " does not cover " + PLAN_POSITION + item.position());
        }
        verifyKindAndOrigin(candidate, membership);
        return item;
    }

    private static void verifyRunBinding(RunExportService.Candidate candidate, RunStatusService.Status status,
            ExecutionContextContent content) {
        if (candidate.runId() != status.runId()) {
            throw binding(candidate.candidateId(), "runId", THE_RUN);
        }
        if (candidate.planId() != status.planId() || !candidate.planDigest().equals(status.planDigest())) {
            throw binding(candidate.candidateId(), "plan binding", THE_RUN);
        }
        if (candidate.planId() != content.planId() || !candidate.planDigest().equals(content.planDigest())) {
            throw binding(candidate.candidateId(), "plan binding", THE_CONTEXT);
        }
    }

    private static PlanItem resolvePlanItem(RunExportService.Candidate candidate, PlanItemIndex planItems) {
        if (planItems.ambiguous().contains(candidate.rowKey())) {
            throw new InputRejected(CANDIDATE + candidate.candidateId() + UNRESOLVED_ROW_KEY);
        }
        PlanItem item = planItems.items().get(candidate.rowKey());
        if (item == null) {
            throw new InputRejected(CANDIDATE + candidate.candidateId() + UNRESOLVED_ROW_KEY);
        }
        return item;
    }

    private static void verifyPlanItemBinding(RunExportService.Candidate candidate, PlanItem item) {
        if (!candidate.unitId().equals(item.unit().unitId())) {
            throw binding(candidate.candidateId(), "unitId", PLAN_POSITION + item.position());
        }
        if (!candidate.effectiveInputId().equals(item.effectiveInputId())) {
            throw binding(candidate.candidateId(), "effectiveInputId", PLAN_POSITION + item.position());
        }
        if (!candidate.targetLanguage().equals(item.unit().targetLanguage())) {
            throw binding(candidate.candidateId(), "targetLanguage", PLAN_POSITION + item.position());
        }
    }

    private static void verifyLivePlanBinding(RunExportService.Candidate candidate, RunQueries.LivePlanBinding live,
            PlanItem item) {
        String prefix = CANDIDATE + candidate.candidateId() + LIVE_BINDING;
        if (!live.present()) {
            throw new InputRejected(prefix + "is missing");
        }
        if (!Boolean.TRUE.equals(live.snapshotMatches())) {
            throw new InputRejected(prefix + "snapshot does not match");
        }
        if (!candidate.unitId().equals(live.unitId())) {
            throw new InputRejected(prefix + "unitId does not match");
        }
        if (!candidate.effectiveInputId().equals(live.effectiveInputId())) {
            throw new InputRejected(prefix + "effectiveInputId does not match");
        }
        if (!live.position().equals(item.position())) {
            throw new InputRejected(prefix + "position " + live.position() + DOES_NOT_MATCH + PLAN_POSITION
                    + item.position());
        }
    }

    private static void verifyKindAndOrigin(RunExportService.Candidate candidate,
            WorkItemDeriver.Membership membership) {
        switch (membership.kind()) {
            case DISPATCH -> verifyDispatch(candidate, membership);
            case APPLY -> verifyApply(candidate, membership);
            default -> throw new InputRejected(CANDIDATE + candidate.candidateId() + " " + WORK_ITEM_POSITION
                    + membership.workItemPosition() + " kind cannot produce a candidate");
        }
    }

    private static void verifyDispatch(RunExportService.Candidate candidate, WorkItemDeriver.Membership membership) {
        CandidateOrigin origin = candidate.origin();
        if (origin != CandidateOrigin.MOCK && origin != CandidateOrigin.PROVIDER) {
            throw new InputRejected(CANDIDATE + candidate.candidateId() + " origin does not match DISPATCH "
                    + WORK_ITEM_POSITION + membership.workItemPosition());
        }
        if (!Objects.equals(candidate.requestId(), membership.targetId())) {
            throw new InputRejected(CANDIDATE + candidate.candidateId() + " requestId does not match DISPATCH "
                    + WORK_ITEM_POSITION + membership.workItemPosition());
        }
    }

    private static void verifyApply(RunExportService.Candidate candidate, WorkItemDeriver.Membership membership) {
        if (candidate.origin() != CandidateOrigin.MEMORY) {
            throw new InputRejected(CANDIDATE + candidate.candidateId() + " origin does not match APPLY "
                    + WORK_ITEM_POSITION + membership.workItemPosition());
        }
    }

    private static void recordCandidate(Map<Integer, RunExportService.Candidate> seen,
            RunExportService.Candidate candidate, PlanItem item) {
        RunExportService.Candidate previous = seen.putIfAbsent(item.position(), candidate);
        if (previous != null) {
            throw new InputRejected("duplicate candidate for " + PLAN_POSITION + item.position()
                    + " (candidates " + previous.candidateId() + " and " + candidate.candidateId() + ")");
        }
    }

    private static void verifyCompleteness(Set<Integer> expected, Map<Integer, RunExportService.Candidate> seen) {
        for (int position : expected) {
            if (!seen.containsKey(position)) {
                throw new InputRejected("missing candidate for " + PLAN_POSITION + position);
            }
        }
    }

    private static InputRejected binding(long candidateId, String field, String expected) {
        return new InputRejected(CANDIDATE + candidateId + " " + field + DOES_NOT_MATCH + expected);
    }

    private record SucceededIndex(Map<Integer, WorkItemDeriver.Membership> memberships,
            Map<Integer, Integer> workItemByPlanPosition) {

        boolean covers(int workItemPosition, int planPosition) {
            Integer owner = workItemByPlanPosition.get(planPosition);
            return owner != null && owner.intValue() == workItemPosition;
        }
    }

    private record PlanItemIndex(Map<String, PlanItem> items, Set<String> ambiguous) {

        static PlanItemIndex of(ExecutionContextContent content) {
            Map<String, PlanItem> items = new HashMap<>();
            Set<String> ambiguous = new HashSet<>();
            for (PlanItem item : content.planItems()) {
                if (items.putIfAbsent(item.rowKey(), item) != null) {
                    ambiguous.add(item.rowKey());
                }
            }
            return new PlanItemIndex(items, ambiguous);
        }
    }
}
