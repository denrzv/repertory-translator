package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.planning.PathPlanner;
import com.github.denrzv.repertorytranslator.domain.planning.PathProjection;
import com.github.denrzv.repertorytranslator.domain.planning.PathRanker;
import com.github.denrzv.repertorytranslator.domain.planning.PlanRow;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The stored report ({@code tp-report-v1}) and the per-item objects. Both contain no live or volatile value: no
 * time, no latest version and no path, so the same plan always renders to the same bytes (design D8).
 */
final class PlanReport {

    static final String FORMAT = "tp-report-v1";
    static final String NO_PROVIDER_CONTACTED = "NO_PROVIDER_CONTACTED";
    static final String MEMORY_NOT_HUMAN_REVIEW = "MEMORY_DECISIONS_ARE_NOT_HUMAN_REVIEW";
    static final String REVALIDATE = "REVALIDATE_RIGHTS_EVIDENCE_AND_GLOSSARY_BEFORE_DISPATCH";
    static final String DISABLED = "DISABLED";
    static final String HYPOTHETICAL = "HYPOTHETICAL";
    static final String MISSING = "MISSING";
    static final String SUPPLIED = "SUPPLIED";
    private static final String STAGE = "stage";
    private static final String COMPLETE = "complete";
    private static final String LOCAL_APPLY = "localApply";
    private static final String REMOTE_TRANSLATION = "remoteTranslation";
    private static final String REMOTE_VERIFICATION = "remoteVerification";

    private PlanReport() {
    }

    static Map<String, Object> report(ComputedPlan plan) {
        PlanInputs inputs = plan.inputs();
        Map<String, Object> report = Tree.object();
        report.put("reportFormat", FORMAT);
        report.put("planDigest", plan.digest());
        report.put("snapshot", snapshot(inputs));
        report.put("definition", new java.util.LinkedHashMap<String, Object>(plan.definition()));
        report.put("mode", inputs.mode().optionName());
        report.put("memoryOnly", inputs.memoryOnly());
        if (inputs.memoryOnly()) {
            Map<String, Object> disabled = Tree.object();
            disabled.put("providerDispatch", DISABLED);
            disabled.put(REMOTE_VERIFICATION, DISABLED);
            disabled.put("fallback", DISABLED);
            report.put("memoryOnlyConstraints", disabled);
        }
        report.put("priority", inputs.priority().optionName());
        report.put("rankBatchSize", inputs.rankBatchSize());
        report.put("pinned", pinned(inputs));
        report.put("selection", selection(plan));
        report.put("routes", routes(plan));
        report.put("paths", paths(plan));
        report.put("firstRound", firstRound(plan));
        report.put("estimate", EstimateReport.of(plan));
        report.put("eligibility", eligibility(plan));
        report.put("notices", List.of(NO_PROVIDER_CONTACTED, com.github.denrzv.repertorytranslator.domain.estimate
                .Estimate.BASIS, com.github.denrzv.repertorytranslator.domain.estimate.Estimate.NOT_A_BILLING_BOUND,
                DispatchEligibility.PLANNING_TIME_ONLY, MEMORY_NOT_HUMAN_REVIEW, PathPlanner.NOT_A_QUALITY_CLAIM));
        return report;
    }

    private static Map<String, Object> snapshot(PlanInputs inputs) {
        Rights rights = inputs.snapshot().registration().rights();
        Map<String, Object> snapshot = Tree.object();
        snapshot.put("ref", inputs.snapshotRef());
        snapshot.put("dataset", inputs.snapshot().ref().dataset().value());
        snapshot.put("sourceLanguage", inputs.sourceLanguage());
        snapshot.put("targetLanguage", PlanInputs.TARGET_LANGUAGE);
        Map<String, Object> r = Tree.object();
        r.put("externalProcessing", rights.externalProcessing().name());
        r.put("crossDatasetReuse", rights.crossDatasetReuse().name());
        r.put("redistribution", rights.redistribution().name());
        snapshot.put("rights", r);
        return snapshot;
    }

    private static Map<String, Object> pinned(PlanInputs inputs) {
        Map<String, Object> pinned = Tree.object();
        pinned.put("memoryRevision", inputs.memoryRevision());
        pinned.put("glossaryVersion", inputs.glossaryVersion());
        pinned.put("profileSha256", inputs.profile() == null ? null : inputs.profile().sha256());
        pinned.put("budget", inputs.budget() == null ? null : inputs.budget().text());
        pinned.put("rules", inputs.planRules());
        return pinned;
    }

    private static Map<String, Object> selection(ComputedPlan plan) {
        ComputedPlan.Selection s = plan.selection();
        Map<String, Object> selection = Tree.object();
        selection.put("scope", plan.inputs().selection().allScopes() ? "ALL_SCOPES" : "DEFAULT");
        selection.put("filters", new java.util.LinkedHashMap<String, Object>(plan.inputs().selection().definition()));
        selection.put("selected", s.selected());
        selection.put("scheduled", plan.itemCount());
        selection.put("preserved", s.preserved());
        selection.put("suppliedScheduledUnchanged", s.suppliedScheduled());
        selection.put("excluded", s.excluded());
        selection.put("excludedByReason", Tree.sorted(s.excludedByReason()));
        return selection;
    }

    private static Map<String, Object> routes(ComputedPlan plan) {
        Map<String, Long> byRoute = new TreeMap<>();
        Map<String, Long> byDecision = new TreeMap<>();
        Map<String, Long> unmatched = new TreeMap<>();
        Map<String, Long> entries = new TreeMap<>();
        Set<String> units = new LinkedHashSet<>();
        Set<String> inputs = new LinkedHashSet<>();
        long transmitted = 0;
        long excluded = 0;
        for (Route route : Route.values()) {
            byRoute.put(route.name(), 0L);
        }
        for (ComputedPlan.Ranked ranked : plan.items()) {
            PlannedItem item = ranked.item();
            byRoute.merge(item.route().name(), 1L, Long::sum);
            byDecision.merge(item.result().decision().name(), 1L, Long::sum);
            if (item.route() == Route.UNMATCHED) {
                unmatched.merge(item.result().decision().name(), 1L, Long::sum);
            }
            item.entryIds().forEach(id -> entries.merge(id, 1L, Long::sum));
            units.add(item.unit().unitId());
            inputs.add(item.input().effectiveInputId());
            transmitted += item.input().hints().size();
            excluded += item.hintsExcluded();
        }
        Map<String, Object> routes = Tree.object();
        routes.put("items", plan.itemCount());
        routes.put("byRoute", new java.util.LinkedHashMap<String, Object>(byRoute));
        routes.put("byMemoryDecision", Tree.sorted(byDecision));
        routes.put("unmatchedByMemoryDecision", Tree.sorted(unmatched));
        routes.put("units", (long) units.size());
        routes.put("effectiveInputs", (long) inputs.size());
        routes.put("glossaryEntries", Tree.sorted(entries));
        routes.put("hintsTransmitted", transmitted);
        routes.put("hintsExcludedByRights", excluded);
        return routes;
    }

    private static Map<String, Object> paths(ComputedPlan plan) {
        PathPlanner.Result r = plan.paths();
        boolean linked = plan.inputs().snapshot().counts().remedyLinks() > 0;
        Map<String, Object> paths = Tree.object();
        paths.put("reportingScope", plan.inputs().selection().allScopes() ? "ALL_SCOPES" : "DEFAULT");
        paths.put("labels", labels(plan));
        List<Object> stages = new ArrayList<>();
        stages.add(stage(PathPlanner.CURRENT, PathPlanner.OBSERVED, r.current(), linked));
        stages.add(stage(PathPlanner.AFTER_MEMORY, PathPlanner.ASSUMES_MEMORY_APPLIED, r.afterMemory(), linked));
        stages.add(stage(PathPlanner.AFTER_PLAN, PathPlanner.ASSUMES_PLAN, r.afterPlan(), linked));
        paths.put("stages", stages);
        paths.put("hypothetical", r.hypothetical() == null ? null
                : stage(PathPlanner.HYPOTHETICAL_UNMATCHED_FILLED, HYPOTHETICAL, r.hypothetical(), linked));
        paths.put("remedyLinked", linked ? "APPLICABLE" : "NOT_APPLICABLE");
        paths.put("notice", PathPlanner.NOT_A_QUALITY_CLAIM);
        return paths;
    }

    private static Map<String, Object> labels(ComputedPlan plan) {
        boolean[] inScope = plan.model().inScope(plan.inputs().selection().allScopes());
        long supplied = 0;
        long gaps = 0;
        for (int i = 0; i < plan.model().size(); i++) {
            if (inScope[i]) {
                supplied += plan.model().row(i).labeled() ? 1 : 0;
                gaps += plan.model().row(i).gap() ? 1 : 0;
            }
        }
        long scheduledGaps = plan.items().stream().filter(r -> plan.model().row(r.item().row()).gap()).count();
        Map<String, Object> labels = Tree.object();
        labels.put("supplied", supplied);
        labels.put("gaps", gaps);
        labels.put("scheduledGaps", scheduledGaps);
        return labels;
    }

    private static Map<String, Object> stage(String name, String basis, PathProjection.Stage stage, boolean linked) {
        Map<String, Object> map = Tree.object();
        map.put(STAGE, name);
        map.put("basis", basis);
        map.put(COMPLETE, stage.complete());
        map.put("remedyLinkedComplete", linked ? stage.linkedComplete() : null);
        return map;
    }

    private static Map<String, Object> firstRound(ComputedPlan plan) {
        long items = 0;
        long codePoints = 0;
        long credit = 0;
        for (ComputedPlan.Ranked ranked : plan.items()) {
            if (ranked.rank().round() == 1) {
                items++;
                codePoints += ranked.item().unit().sourceCodePoints();
                credit += ranked.rank().credit();
            }
        }
        Map<String, Object> first = Tree.object();
        first.put("round", 1);
        first.put("items", items);
        first.put("sourceCodePoints", codePoints);
        first.put("summedCredit", credit);
        first.put("creditBasis", plan.inputs().memoryOnly() ? HYPOTHETICAL : PathPlanner.ASSUMES_PLAN);
        return first;
    }

    private static Map<String, Object> eligibility(ComputedPlan plan) {
        Map<String, Map<String, Long>> counts = new java.util.LinkedHashMap<>();
        counts.put(LOCAL_APPLY, new TreeMap<>());
        counts.put(REMOTE_TRANSLATION, new TreeMap<>());
        counts.put(REMOTE_VERIFICATION, new TreeMap<>());
        for (ComputedPlan.Ranked ranked : plan.items()) {
            DispatchEligibility.Values v = ranked.item().eligibility();
            counts.get(LOCAL_APPLY).merge(v.localApply(), 1L, Long::sum);
            counts.get(REMOTE_TRANSLATION).merge(v.remoteTranslation(), 1L, Long::sum);
            counts.get(REMOTE_VERIFICATION).merge(v.remoteVerification(), 1L, Long::sum);
        }
        Map<String, Object> eligibility = Tree.object();
        eligibility.put("rule", DispatchEligibility.VERSION);
        eligibility.put("dispatchable", plan.dispatch().dispatchable());
        eligibility.put("dispatchBlockReason", plan.dispatch().reason());
        eligibility.put("notice", DispatchEligibility.PLANNING_TIME_ONLY);
        eligibility.put("revalidation", REVALIDATE);
        Map<String, Object> byOperation = Tree.object();
        counts.forEach((operation, values) -> byOperation.put(operation, Tree.sorted(values)));
        eligibility.put("counts", byOperation);
        return eligibility;
    }

    /** The per-item object printed by {@code --jsonl} and stored with the item. */
    static Map<String, Object> item(ComputedPlan plan, ComputedPlan.Ranked ranked) {
        PlannedItem item = ranked.item();
        PlanRow row = plan.model().row(item.row());
        PathRanker.Ranked rank = ranked.rank();
        Map<String, Object> map = Tree.object();
        map.put("planDigest", plan.digest());
        map.put("position", ranked.position());
        map.put("round", rank.round());
        map.put("credit", rank.credit());
        map.put("creditBasis", item.route() == Route.UNMATCHED ? HYPOTHETICAL : PathPlanner.ASSUMES_PLAN);
        map.put("rowKey", row.rowKey());
        map.put("nativeId", nativeId(row.nativeId()));
        map.put("chapterId", row.chapterId());
        map.put("depth", plan.model().depth(item.row()));
        map.put("sourceText", row.sourceText());
        if (item.segmentStrategy()) {
            map.put("flatParentRowKey", item.flatParentRowKey());
        }
        map.put("labelState", labelState(row));
        map.put("route", item.route().name());
        map.put("memoryDecision", item.result().decision().name());
        map.put("memoryTier", ItemBinder.tier(item.result()));
        map.put("memoryResultSha256", item.lookupDigest());
        map.put("reuseText", item.reuseText());
        map.put("reuseEvidenceIds", item.reuseEvidence());
        map.put("glossaryEntryIds", item.entryIds());
        map.put("hintsTransmitted", item.input().hints().size());
        map.put("hintsExcludedByRights", item.hintsExcluded());
        map.put("unitId", item.unit().unitId());
        map.put("strategy", item.unit().strategy().name());
        map.put("effectiveInputId", item.input().effectiveInputId());
        map.put("contextHash", item.contextHash());
        Map<String, Object> codePoints = Tree.object();
        codePoints.put("source", item.unit().sourceCodePoints());
        codePoints.put("context", item.unit().contextCodePoints());
        codePoints.put("glossary", item.input().glossaryCodePoints());
        codePoints.put("hints", item.input().hintCodePoints());
        map.put("codePoints", codePoints);
        Map<String, Object> eligibility = Tree.object();
        eligibility.put(LOCAL_APPLY, item.eligibility().localApply());
        eligibility.put(REMOTE_TRANSLATION, item.eligibility().remoteTranslation());
        eligibility.put(REMOTE_VERIFICATION, item.eligibility().remoteVerification());
        map.put("eligibility", eligibility);
        return map;
    }

    static String labelState(PlanRow row) {
        return row.labeled() ? SUPPLIED : MISSING;
    }

    private static Object nativeId(TypedValue value) {
        return switch (value) {
            case TypedValue.Int(long number) -> number;
            case TypedValue.Text(String text) -> text;
            case TypedValue.Null ignored -> null;
        };
    }
}
