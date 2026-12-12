package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.List;
import java.util.Map;

/**
 * One looked-up row: identity, source text, quarantine reasons and the match result. When an evidence policy
 * lowered the decision, {@code cappingPolicies} lists the policy version of each source dataset involved (0 is
 * the default policy).
 */
public record LookupRow(String rowKey, TypedValue nativeId, String sourceText, List<String> quarantineReasons,
        MatchResult result, Map<String, Integer> cappingPolicies) {

    public LookupRow {
        quarantineReasons = List.copyOf(quarantineReasons);
        cappingPolicies = Map.copyOf(cappingPolicies);
    }
}
