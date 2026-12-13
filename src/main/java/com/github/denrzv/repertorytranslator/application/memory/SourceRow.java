package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.List;

/**
 * One source row of a published snapshot as memory needs it: identity, scope, path kind, verbatim ancestor texts
 * (root first, for {@code RESOLVED} rows only), quarantine reasons (empty when eligible), source text and supplied label with its tag.
 */
public record SourceRow(String rowKey, TypedValue nativeId, String scope, PathKind kind, List<String> ancestors,
        List<String> quarantineReasons, String sourceText, String suppliedLabel, String suppliedTag) {

    public SourceRow {
        ancestors = List.copyOf(ancestors);
        quarantineReasons = List.copyOf(quarantineReasons);
    }

    /** Returns true when the row is quarantined. */
    public boolean quarantined() {
        return !quarantineReasons.isEmpty();
    }
}
