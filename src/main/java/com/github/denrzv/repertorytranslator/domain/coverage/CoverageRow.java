package com.github.denrzv.repertorytranslator.domain.coverage;

import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.Objects;

/** The stored facts about one row that coverage needs (design D11). */
public record CoverageRow(String rowKey, long sourcePosition, String scope, PathKind kind, String parentRowKey,
        Integer depth, Facts facts) {

    /** Label and eligibility facts of a row. */
    public record Facts(boolean labeled, long sourceCodePoints, boolean quarantined, boolean hasEligibleLink) {
    }

    public CoverageRow {
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(facts, "facts");
    }
}
