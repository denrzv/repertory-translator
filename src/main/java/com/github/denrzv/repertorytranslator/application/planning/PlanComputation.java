package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.estimate.Estimate;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateItem;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.Estimator;
import com.github.denrzv.repertorytranslator.domain.estimate.UnrepresentableEstimate;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.domain.planning.CodePointOrder;
import com.github.denrzv.repertorytranslator.domain.planning.ContextHash;
import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.FlatStrategy;
import com.github.denrzv.repertorytranslator.domain.planning.GlossaryApplicability;
import com.github.denrzv.repertorytranslator.domain.planning.HintSelection;
import com.github.denrzv.repertorytranslator.domain.planning.Mode;
import com.github.denrzv.repertorytranslator.domain.planning.PathPlanner;
import com.github.denrzv.repertorytranslator.domain.planning.PathRanker;
import com.github.denrzv.repertorytranslator.domain.planning.PlanDigest;
import com.github.denrzv.repertorytranslator.domain.planning.PlanRow;
import com.github.denrzv.repertorytranslator.domain.planning.PlanSelection;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.planning.SelectionRejected;
import com.github.denrzv.repertorytranslator.domain.planning.TermMatch;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The deterministic planning pipeline shared by preview and create (design D2, steps 2 to 7). */
final class PlanComputation {

    /** The excluded reason of a row without a complete path. */
    static final String UNRESOLVED_PATH = "UNRESOLVED_PATH";
    static final String NONE = "none";
    /** Every rule version a plan depends on, in the order of design D7. */
    static final List<String> RULES = List.of(TermMatch.VERSION, GlossaryApplicability.VERSION,
            TranslationUnit.VERSION, HintSelection.VERSION, EffectiveInput.VERSION, DispatchEligibility.VERSION,
            ContextHash.VERSION, "tm-key-v1", "agree-v1", "upstream-v1", com.github.denrzv.repertorytranslator.domain.estimate.Estimate.RULE, PlanReport.FORMAT);
    static final String FLAT_SEGMENT_RULE = "tp-flat-seg-v1";

    private PlanComputation() {
    }

    static ComputedPlan compute(PlanQueries queries, PlanInputs inputs) {
        SnapshotModel model = new SnapshotModel(queries.planRows(inputs.snapshot().ref()));
        PlanSelection.Resolved resolved = resolve(inputs.selection(), model);
        MemoryLookup memory = new MemoryLookup(queries, inputs, model);
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < model.size(); i++) {
            if (resolved.preselected(i) && (inputs.selection().needsDecision() || schedulable(inputs, model.row(i)))) {
                candidates.add(i);
            }
        }
        memory.match(candidates);
        List<Integer> selected = resolved.select(i -> {
            var result = memory.result(i);
            return result == null ? ReuseDecision.NO_MATCH : result.decision();
        });
        Classified classified = classify(inputs, model, selected);
        ItemBinder binder = new ItemBinder(inputs, model, memory);
        List<PlannedItem> bound = classified.scheduled().stream().map(binder::bind).toList();
        PathPlanner.Result paths = rank(inputs, model, bound);
        List<ComputedPlan.Ranked> items = order(bound, paths);
        DispatchEligibility.Plan dispatch = dispatch(items);
        var estimate = estimate(estimateItems(model, items),
                inputs.profile() == null ? null : inputs.profile().profile(), inputs.memoryOnly());
        Map<String, List<String>> definition = definition(inputs);
        String digest = PlanDigest.of(definition, items.stream().map(r -> key(model, r)).toList());
        return new ComputedPlan(inputs, model, classified.counts(), items, paths, estimate, dispatch, definition,
                digest);
    }

    /** An overflowing estimate is a hard input check failure (exit 3), never a wrapped or negative count. */
    private static Estimate estimate(List<EstimateItem> items, EstimateProfile profile, boolean memoryOnly) {
        try {
            return Estimator.estimate(items, profile, memoryOnly);
        } catch (UnrepresentableEstimate e) {
            throw new InputRejected(e.getMessage(), e);
        }
    }

    private static PlanSelection.Resolved resolve(PlanSelection selection, SnapshotModel model) {
        try {
            return selection.resolve(model.rows());
        } catch (SelectionRejected e) {
            throw new InvalidRequest(e.getMessage(), e);
        }
    }

    /** Whether a row would be scheduled if selected: eligible, with a path, and a gap unless translating all. */
    private static boolean schedulable(PlanInputs inputs, PlanRow row) {
        return !row.quarantined() && row.kind() != PathKind.UNRESOLVED
                && (row.gap() || inputs.mode() == Mode.TRANSLATE_ALL);
    }

    private record Classified(ComputedPlan.Selection counts, List<Integer> scheduled) {
    }

    private static Classified classify(PlanInputs inputs, SnapshotModel model, List<Integer> selected) {
        Map<String, Long> reasons = new TreeMap<>(CodePointOrder.TEXT);
        List<Integer> scheduled = new ArrayList<>();
        long preserved = 0;
        long supplied = 0;
        long excluded = 0;
        for (int i : selected) {
            PlanRow row = model.row(i);
            if (row.quarantined() || row.kind() == PathKind.UNRESOLVED) {
                excluded++;
                List<String> why = row.quarantined() ? row.quarantineReasons() : List.of(UNRESOLVED_PATH);
                why.forEach(r -> reasons.merge(r, 1L, Long::sum));
            } else if (row.labeled() && inputs.mode() == Mode.FILL_MISSING) {
                preserved++;
            } else {
                supplied += row.labeled() ? 1 : 0;
                scheduled.add(i);
            }
        }
        return new Classified(new ComputedPlan.Selection(selected.size(), preserved, supplied, excluded, reasons),
                scheduled);
    }

    private static PathPlanner.Result rank(PlanInputs inputs, SnapshotModel model, List<PlannedItem> items) {
        int[] memoryRows = items.stream().filter(p -> p.route() == Route.MEMORY).mapToInt(PlannedItem::row).toArray();
        int[] otherRows = items.stream().filter(p -> p.route() != Route.MEMORY).mapToInt(PlannedItem::row).toArray();
        Comparator<Integer> tieBreak = Comparator.<Integer>comparingInt(model::depth)
                .thenComparing(i -> model.row(i).nativeId(), CodePointOrder.NATIVE_ID)
                .thenComparing(i -> model.row(i).rowKey(), CodePointOrder.TEXT);
        return PathPlanner.plan(model.graph(), memoryRows, otherRows, inputs.memoryOnly(), inputs.priority(),
                inputs.rankBatchSize(), tieBreak, model.inScope(inputs.selection().allScopes()), model.remedyLinked());
    }

    private static List<ComputedPlan.Ranked> order(List<PlannedItem> bound, PathPlanner.Result paths) {
        Map<Integer, PlannedItem> byRow = new HashMap<>();
        bound.forEach(p -> byRow.put(p.row(), p));
        List<ComputedPlan.Ranked> items = new ArrayList<>(bound.size());
        for (PathRanker.Ranked rank : paths.ranked()) {
            items.add(new ComputedPlan.Ranked(items.size() + 1, byRow.get(rank.row()), rank));
        }
        return items;
    }

    private static DispatchEligibility.Plan dispatch(List<ComputedPlan.Ranked> items) {
        long provider = 0;
        long eligible = 0;
        for (ComputedPlan.Ranked ranked : items) {
            if (ranked.item().route() == Route.PROVIDER) {
                provider++;
                eligible += DispatchEligibility.ELIGIBLE.equals(ranked.item().eligibility().remoteTranslation()) ? 1 : 0;
            }
        }
        return DispatchEligibility.plan(provider, eligible);
    }

    static List<EstimateItem> estimateItems(SnapshotModel model, List<ComputedPlan.Ranked> items) {
        List<EstimateItem> estimate = new ArrayList<>(items.size());
        for (ComputedPlan.Ranked ranked : items) {
            PlannedItem item = ranked.item();
            TranslationUnit unit = item.unit();
            estimate.add(new EstimateItem(item.route(), unit.unitId(), item.input().effectiveInputId(),
                    unit.context(), unit.sourceCodePoints(), unit.contextCodePoints(),
                    item.input().glossaryCodePoints(), item.input().hintCodePoints(), item.reuseText(),
                    item.hypotheticalBlock(), item.hintsExcluded()));
        }
        return estimate;
    }

    private static PlanDigest.ItemKey key(SnapshotModel model, ComputedPlan.Ranked ranked) {
        PlannedItem item = ranked.item();
        return new PlanDigest.ItemKey(model.row(item.row()).rowKey(), item.route(), item.unit().unitId(),
                item.input().effectiveInputId(), item.eligibility().remoteTranslation(),
                item.eligibility().remoteVerification(), item.contextHash(), ranked.rank().round(),
                ranked.rank().credit());
    }

    /** The canonical definition in the field order of design D7; every value a list of texts. */
    static Map<String, List<String>> definition(PlanInputs inputs) {
        Rights rights = inputs.snapshot().registration().rights();
        Map<String, List<String>> definition = new LinkedHashMap<>();
        definition.put("snapshot", List.of(inputs.snapshotRef()));
        definition.put("rights", List.of(rights.externalProcessing().name(), rights.crossDatasetReuse().name(),
                rights.redistribution().name()));
        definition.put("languages", List.of(inputs.sourceLanguage(), PlanInputs.TARGET_LANGUAGE));
        definition.put("mode", List.of(inputs.mode().name()));
        definition.put("memoryOnly", List.of(Boolean.toString(inputs.memoryOnly())));
        if (inputs.flatStrategy() == FlatStrategy.SEGMENTS) {
            definition.put("flatStrategy", List.of(inputs.flatStrategy().name()));
        }
        inputs.selection().definition().forEach((name, values) -> definition.put("filter." + name, values));
        definition.put("priority", List.of(inputs.priority().name()));
        definition.put("rankBatchSize", List.of(Integer.toString(inputs.rankBatchSize())));
        definition.put("memoryRevision", List.of(Long.toString(inputs.memoryRevision())));
        definition.put("glossaryVersion", List.of(Integer.toString(inputs.glossaryVersion())));
        definition.put("profileSha256", List.of(inputs.profile() == null ? NONE : inputs.profile().sha256()));
        definition.put("budget", List.of(inputs.budget() == null ? NONE : inputs.budget().text()));
        definition.put("rules", inputs.planRules());
        return definition;
    }
}
