package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.List;
import java.util.Map;

/**
 * One looked-up row with its own provenance: the snapshot reference and memory revision read, identity, source
 * text, quarantine reasons and the match result. {@code policies} gives the policy version in force at the
 * revision for every source dataset of the result's forms; when an evidence policy lowered the decision,
 * {@code cappingPolicies} lists the versions involved (0 is the default policy).
 */
public record LookupRow(String snapshotRef, long revision, String rowKey, TypedValue nativeId, String sourceText,
        List<String> quarantineReasons, MatchResult result, Map<String, Integer> policies,
        Map<String, Integer> cappingPolicies) {

    public LookupRow {
        quarantineReasons = List.copyOf(quarantineReasons);
        policies = Map.copyOf(policies);
        cappingPolicies = Map.copyOf(cappingPolicies);
    }
}
