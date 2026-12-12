package com.github.denrzv.repertorytranslator.domain.memory;

import java.util.List;

/**
 * The result for one row: decision, best tier (null without a match), forms in order, the number of excluded
 * evidence entries, whether an evidence policy lowered the decision, and the evidence IDs it depends on.
 */
public record MatchResult(ReuseDecision decision, KeyKind tier, List<MatchForm> forms, int excluded,
        boolean cappedByPolicy, List<String> dependencies) {

    /** The reason reported when a cap lowered the decision. */
    public static final String CAPPED_BY = "UPSTREAM_EVIDENCE_POLICY";

    public MatchResult {
        forms = List.copyOf(forms);
        dependencies = List.copyOf(dependencies);
    }

    static MatchResult of(ReuseDecision decision) {
        return new MatchResult(decision, null, List.of(), 0, false, List.of());
    }
}
