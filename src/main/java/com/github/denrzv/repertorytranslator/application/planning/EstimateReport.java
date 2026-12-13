package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.estimate.Budget;
import com.github.denrzv.repertorytranslator.domain.estimate.Component;
import com.github.denrzv.repertorytranslator.domain.estimate.CostLine;
import com.github.denrzv.repertorytranslator.domain.estimate.Estimate;
import com.github.denrzv.repertorytranslator.domain.estimate.VerificationPopulation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The {@code estimate} section of a {@code tp-report-v1} report (design D6, D9). */
final class EstimateReport {

    static final String TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED = "TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED";
    static final String GRANTS_NO_PERMISSION = "ESTIMATE_GRANTS_NO_PERMISSION_TO_SEND";
    static final String CODE_POINTS_APPROXIMATE = "CODE_POINTS_APPROXIMATE_BILLED_CHARACTERS";
    static final String BILLING_RULES_NOT_VERIFIED = "PROVIDER_BILLING_RULES_NOT_VERIFIED";
    static final String PARTIAL_LABEL = "ELIGIBLE_WORK_ONLY";
    private static final String STATE = "state";
    private static final String REQUESTS = "requests";
    private static final String CURRENCY = "currency";
    private static final String REASONS = "reasons";
    private static final String SCENARIO = "scenario";
    private static final String BLOCKED_BY_REASON = "blockedByReason";

    private EstimateReport() {
    }

    static Map<String, Object> of(ComputedPlan plan) {
        Estimate estimate = plan.estimate();
        PlanInputs inputs = plan.inputs();
        Map<String, Object> section = Tree.object();
        section.put("rule", Estimate.RULE);
        section.put("profileSha256", inputs.profile() == null ? null : inputs.profile().sha256());
        section.put("profileNote", inputs.profile() == null ? null : inputs.profile().profile().note());
        section.put("basis", Estimate.BASIS);
        section.put("billingBound", Estimate.NOT_A_BILLING_BOUND);
        section.put("notices", List.of(CODE_POINTS_APPROXIMATE, BILLING_RULES_NOT_VERIFIED));
        if (!inputs.snapshotPermitted()) {
            section.put("dispatchHypothesis", TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED);
            section.put("permission", GRANTS_NO_PERMISSION);
        }
        section.put("dispatchable", plan.dispatch().dispatchable());
        section.put("dispatchBlockReason", plan.dispatch().reason());
        Map<String, Object> volumes = Tree.object();
        volumes.put("provider", volumes(estimate.provider()));
        volumes.put("all", volumes(estimate.all()));
        section.put("volumes", volumes);
        section.put(REQUESTS, requests(estimate.requests()));
        section.put("verification", population(estimate.population()));
        section.put("lines", estimate.lines().stream().map(EstimateReport::line).toList());
        section.put("totals", estimate.totals().stream().map(EstimateReport::total).toList());
        section.put("budget", budget(inputs.budget(), estimate));
        return section;
    }

    private static Map<String, Object> volumes(Estimate.Volumes v) {
        Map<String, Object> map = Tree.object();
        map.put("items", v.items());
        map.put("units", v.units());
        map.put("effectiveInputs", v.effectiveInputs());
        Map<String, Object> codePoints = Tree.object();
        codePoints.put(Component.SOURCE.name(), v.source());
        codePoints.put(Component.CONTEXT.name(), v.contextPerGroup());
        codePoints.put(Component.GLOSSARY.name(), v.glossary());
        codePoints.put(Component.HINTS.name(), v.hints());
        codePoints.put("OUTPUT", v.output());
        map.put("codePoints", codePoints);
        map.put("contextCounting", "ONCE_PER_REQUEST_GROUP");
        map.put("hintsExcludedByRights", v.hintsExcluded());
        return map;
    }

    private static Map<String, Object> requests(Estimate.Requests r) {
        Map<String, Object> map = Tree.object();
        map.put("groups", r.groups());
        map.put(REQUESTS, r.requests());
        map.put("oversized", r.oversized());
        map.put(REASONS, r.reasons());
        return map;
    }

    private static Map<String, Object> population(Estimate.Population p) {
        Map<String, Object> map = Tree.object();
        map.put("subjects", p.subjects());
        map.put(BLOCKED_BY_REASON, Tree.sorted(p.blockedByReason()));
        map.put("expected", counts(p.expected()));
        map.put("conservative", counts(p.conservative()));
        return map;
    }

    private static Map<String, Object> counts(VerificationPopulation.Counts c) {
        Map<String, Object> map = Tree.object();
        map.put("highRisk", c.highRisk());
        map.put("baselineTarget", c.baselineTarget());
        map.put("baselineSample", c.baselineSample());
        map.put("verified", c.verified());
        map.put("repaired", c.repaired());
        map.put("repairAttempts", c.attempts());
        return map;
    }

    private static Map<String, Object> line(CostLine line) {
        Map<String, Object> map = Tree.object();
        map.put(SCENARIO, line.scenario());
        map.put("operation", line.operation());
        map.put("role", line.role().fieldName());
        map.put(STATE, line.state().name());
        map.put(CURRENCY, line.currency());
        map.put("cost", line.cost() == null ? null : line.cost().text());
        map.put(REASONS, line.reasons());
        map.put("operations", line.operations());
        map.put("excludedBlocked", line.excludedBlocked());
        map.put(BLOCKED_BY_REASON, Tree.sorted(line.blockedByReason()));
        CostLine.Volume v = line.volume();
        Map<String, Object> volume = Tree.object();
        Map<String, Object> input = Tree.object();
        v.inputCodePoints().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(e -> input.put(e.getKey().name(), e.getValue()));
        volume.put("inputCodePoints", input);
        volume.put("outputCodePoints", v.outputCodePoints());
        volume.put(REQUESTS, v.requests());
        volume.put("billedCharacters", v.billedCharacters());
        volume.put("inputTokens", v.inputTokens());
        volume.put("outputTokens", v.outputTokens());
        map.put("volume", volume);
        return map;
    }

    private static Map<String, Object> total(Estimate.ScenarioTotal total) {
        Map<String, Object> map = Tree.object();
        map.put(SCENARIO, total.scenario());
        map.put("coverage", total.coverage());
        if (Estimate.PARTIAL.equals(total.coverage())) {
            map.put("label", PARTIAL_LABEL);
        }
        map.put("unknown", total.unknown());
        map.put("unknownReasons", total.unknownReasons());
        map.put(BLOCKED_BY_REASON, Tree.sorted(total.blockedByReason()));
        List<Object> currencies = new ArrayList<>();
        for (Estimate.CurrencyTotal c : total.currencies()) {
            Map<String, Object> currency = Tree.object();
            currency.put(CURRENCY, c.currency());
            currency.put(STATE, c.known() ? "KNOWN" : CostLine.State.UNKNOWN.name());
            currency.put("amount", c.known() ? c.partialSum().toPlainString() : null);
            currency.put("knownPartialSum", c.partialSum().toPlainString());
            currencies.add(currency);
        }
        map.put("currencies", currencies);
        return map;
    }

    private static Object budget(Budget budget, Estimate estimate) {
        if (budget == null) {
            return null;
        }
        Map<String, Object> map = Tree.object();
        map.put("budget", budget.text());
        map.put("enforced", false);
        List<Object> results = new ArrayList<>();
        for (Estimate.ScenarioTotal total : estimate.totals()) {
            Budget.Result result = budget.compare(total, estimate.lines());
            Map<String, Object> entry = Tree.object();
            entry.put(SCENARIO, result.scenario());
            entry.put("result", result.result());
            entry.put("reason", result.reason());
            if (Budget.BLOCKED_WORK_EXCLUDED.equals(result.reason())) {
                entry.put(BLOCKED_BY_REASON, Tree.sorted(total.blockedByReason()));
            }
            results.add(entry);
        }
        map.put("results", results);
        return map;
    }
}
