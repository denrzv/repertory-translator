package com.github.denrzv.repertorytranslator.domain.estimate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * The result of {@code estimate-v1}: volumes, translation requests, the verification population, cost lines of the
 * {@code EXPECTED} and {@code CONSERVATIVE} scenarios, and their per-currency totals with workload coverage.
 */
public record Estimate(Volumes provider, Volumes all, Requests requests, Population population,
        List<CostLine> lines, List<ScenarioTotal> totals) {

    public static final String RULE = "estimate-v1";
    public static final String EXPECTED = "EXPECTED";
    public static final String CONSERVATIVE = "CONSERVATIVE";
    public static final String BASIS = "ESTIMATE_NOT_BILL";
    public static final String NOT_A_BILLING_BOUND = "NOT_A_BILLING_BOUND";
    public static final String COMPLETE = "COMPLETE";
    public static final String PARTIAL = "PARTIAL";

    /** Code-point volumes, counted once per distinct effective input; context once per request group. */
    public record Volumes(long items, long units, long effectiveInputs, long source, long contextPerGroup,
            long glossary, long hints, long hintsExcluded, Long output) {
    }

    /** Translation request groups and requests; requests are null without batching limits. */
    public record Requests(long groups, Long requests, Long oversized, List<String> reasons) {

        public Requests {
            reasons = List.copyOf(reasons);
        }
    }

    /** The verification population, the subjects blocked by rights, and the counts of both scenarios. */
    public record Population(long subjects, Map<String, Long> blockedByReason,
            VerificationPopulation.Counts expected, VerificationPopulation.Counts conservative) {

        public Population {
            blockedByReason = Map.copyOf(blockedByReason);
        }

        public long blocked() {
            return blockedByReason.values().stream().mapToLong(Long::longValue).sum();
        }
    }

    /** One scenario's totals per currency, in code-point order of the currency code. */
    public record ScenarioTotal(String scenario, List<CurrencyTotal> currencies, boolean unknown,
            List<String> unknownReasons, String coverage, Map<String, Long> blockedByReason) {

        public ScenarioTotal {
            currencies = List.copyOf(currencies);
            unknownReasons = List.copyOf(unknownReasons);
            blockedByReason = Map.copyOf(blockedByReason);
        }
    }

    /** A currency total: known, or unknown with the known partial sum. */
    public record CurrencyTotal(String currency, boolean known, BigDecimal partialSum) {
    }

    public Estimate {
        lines = List.copyOf(lines);
        totals = List.copyOf(totals);
    }
}
