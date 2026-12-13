package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.List;
import java.util.Objects;

/**
 * One row of a snapshot as planning sees it: identity, rendered chapter ID (or null), scope, path kind, parent row
 * index (or {@link PathGraph#NONE}) and depth for {@code RESOLVED} rows, whether a label is supplied, quarantine
 * reasons, whether it has a resolved, eligible remedy link, and its verbatim source text.
 */
public record PlanRow(String rowKey, TypedValue nativeId, String chapterId, String scope, PathKind kind, int parent,
        int depth, boolean labeled, List<String> quarantineReasons, boolean remedyLinked, String sourceText) {

    public PlanRow {
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(nativeId, "nativeId");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(sourceText, "sourceText");
        quarantineReasons = List.copyOf(quarantineReasons);
    }

    public boolean quarantined() {
        return !quarantineReasons.isEmpty();
    }

    /** Whether the row is a gap as defined for coverage. */
    public boolean gap() {
        return !labeled;
    }
}
