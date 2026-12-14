package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.memory.MemoryMatcher;
import com.github.denrzv.repertorytranslator.application.memory.SourceRow;
import com.github.denrzv.repertorytranslator.application.planning.ProfileReader;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.RoleName;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.HintSelection;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Loads a {@link PlanDispatchContext} in one consistent read (task 2.2). The snapshot right, glossary approval and
 * hint evidence are read now: glossary entries must be active at the current glossary version, and every
 * transmitted hint must still be selected by rule {@code tm-hint-v1} at the latest memory revision, where an
 * evidence entry is transmittable when its own snapshot is the plan's (and that snapshot permits external
 * processing now) or its recorded right is {@code PERMITTED}.
 */
public final class PlanContextLoader {

    private final ProfileReader profiles;

    public PlanContextLoader(ProfileReader profiles) {
        this.profiles = profiles;
    }

    public Optional<PlanDispatchContext> load(ProviderQueries queries, long planId) {
        return queries.consistent(() -> queries.dispatchPlan(planId).map(plan -> context(queries, plan, null)));
    }

    /**
     * Loads the current context evaluating hint evidence only for the given plan positions; other positions keep
     * no hint problems in this load, so targeted authorization never evaluates another request's hints.
     */
    public Optional<PlanDispatchContext> load(ProviderQueries queries, long planId, Collection<Integer> positions) {
        return queries.consistent(() -> queries.dispatchPlan(planId).map(plan -> context(queries, plan,
                Set.copyOf(positions))));
    }

    private PlanDispatchContext context(ProviderQueries queries, DispatchPlan plan, Set<Integer> requested) {
        RightsDecision right = queries.publishedSnapshot(SnapshotRef.parse(plan.snapshotRef()))
                .map(SnapshotInfo::registration).map(r -> r.rights().externalProcessing())
                .orElse(RightsDecision.UNKNOWN);
        List<DispatchItem> items = requested == null ? queries.providerItems(plan.planId())
                : queries.providerItems(plan.planId(), requested);
        Set<String> approved = approvedEntries(queries, items);
        Map<Integer, List<Refusal>> hints = hintProblems(queries, plan, right, items, requested);
        List<PlanDispatchContext.ContextItem> context = new ArrayList<>(items.size());
        for (DispatchItem item : items) {
            context.add(new PlanDispatchContext.ContextItem(item, eligibility(item), glossary(item.input(), approved),
                    hints.getOrDefault(item.position(), List.of())));
        }
        return new PlanDispatchContext(plan, right, role(plan), context);
    }

    private static Set<String> approvedEntries(ProviderQueries queries, List<DispatchItem> items) {
        Set<String> referenced = items.stream().flatMap(item -> item.input().glossary().stream())
                .map(EffectiveInput.Term::entryId).collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        if (referenced.isEmpty()) {
            return Set.of();
        }
        return queries.activeGlossaryEntries(queries.glossaryVersion(), referenced);
    }

    private EstimateProfile.Role role(DispatchPlan plan) {
        if (plan.profileJson() == null) {
            return null;
        }
        return profiles.parse(plan.profileJson()).profile().role(RoleName.TRANSLATION);
    }

    private static List<Refusal> eligibility(DispatchItem item) {
        if (DispatchEligibility.ELIGIBLE.equals(item.remoteTranslation())) {
            return List.of();
        }
        String reason = DispatchEligibility.reason(item.remoteTranslation());
        return List.of(new Refusal(RefusalReason.ITEM_NOT_ELIGIBLE, reason == null ? item.remoteTranslation()
                : reason));
    }

    private static List<Refusal> glossary(EffectiveInput input, Set<String> approved) {
        return input.glossary().stream().filter(t -> !approved.contains(t.entryId()))
                .map(t -> new Refusal(RefusalReason.GLOSSARY_ENTRY_NOT_APPROVED, t.entryId())).toList();
    }

    private static Map<Integer, List<Refusal>> hintProblems(ProviderQueries queries, DispatchPlan plan,
            RightsDecision right, List<DispatchItem> items, Set<Integer> requested) {
        List<DispatchItem> hinted = items.stream().filter(i -> !i.input().hints().isEmpty())
                .filter(i -> requested == null || requested.contains(i.position())).toList();
        Map<Integer, List<Refusal>> problems = new HashMap<>();
        if (hinted.isEmpty()) {
            return problems;
        }
        MemoryMatcher matcher = new MemoryMatcher(queries, queries.latestPublishedRevision());
        DatasetId dataset = new DatasetId(plan.datasetId());
        List<MemoryMatcher.Target> targets = hinted.stream().map(i -> new MemoryMatcher.Target(plan.snapshotRef(),
                dataset, plan.sourceLanguage(), row(i))).toList();
        List<MatchResult> results = matcher.match(targets);
        Predicate<String> transmittable = id -> {
            MemoryMatcher.EvidenceSource source = matcher.source(id);
            if (source == null) {
                return false;
            }
            return source.snapshotRef().equals(plan.snapshotRef()) ? right == RightsDecision.PERMITTED
                    : source.externalProcessing() == RightsDecision.PERMITTED;
        };
        for (int k = 0; k < hinted.size(); k++) {
            List<Refusal> found = hintProblems(hinted.get(k), results.get(k), transmittable);
            if (!found.isEmpty()) {
                problems.put(hinted.get(k).position(), found);
            }
        }
        return problems;
    }

    private static List<Refusal> hintProblems(DispatchItem item, MatchResult result,
            Predicate<String> transmittable) {
        List<String> hints = item.input().hints();
        List<String> selected = HintSelection.select(result, transmittable).texts();
        boolean hintDecision = result.decision() == ReuseDecision.SUGGESTION || result.decision() == ReuseDecision.HINT;
        List<Refusal> problems = new ArrayList<>();
        for (int h = 0; h < hints.size(); h++) {
            String hint = hints.get(h);
            if (selected.contains(hint)) {
                continue;
            }
            boolean present = hintDecision && result.forms().stream().anyMatch(f -> f.text().equals(hint));
            problems.add(new Refusal(present ? RefusalReason.HINT_EVIDENCE_NOT_PERMITTED
                    : RefusalReason.HINT_EVIDENCE_NOT_ACTIVE, "position " + item.position() + " hint " + (h + 1)));
        }
        return problems;
    }

    private static SourceRow row(DispatchItem item) {
        PathKind kind = item.unit().strategy() == Strategy.TREE_LABEL ? PathKind.RESOLVED : PathKind.FLAT;
        return new SourceRow(item.rowKey(), TypedValue.NULL, null, kind, item.unit().context(), List.of(),
                item.unit().sourceText(), null, null);
    }
}
