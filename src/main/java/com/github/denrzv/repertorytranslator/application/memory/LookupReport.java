package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import java.util.Map;

/**
 * The lookup summary: snapshot, revision read, scope and row selection, counts of selected rows by decision and
 * by tier ({@code NONE} without a match), and the policy version applied per source dataset (0 is the default).
 */
public record LookupReport(SnapshotInfo snapshot, long revision, String scope, String rows, long selected,
        Map<ReuseDecision, Long> byDecision, Map<String, Long> byTier, Map<String, Integer> policies) {

    public LookupReport {
        byDecision = Map.copyOf(byDecision);
        byTier = Map.copyOf(byTier);
        policies = Map.copyOf(policies);
    }
}
