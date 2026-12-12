package com.github.denrzv.repertorytranslator.domain.source;

import java.util.List;
import java.util.Objects;

/**
 * One source rubric row. {@code fields} holds every contract column or record field, in name order, with its
 * typed value; it is the verbatim record and the content-digest input.
 */
public record SourceRubric(RowKey rowKey, long sourcePosition, RubricHierarchy hierarchy, String sourceText,
        SuppliedLocalization supplied, String scope, List<Field> fields) {

    public SourceRubric {
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(hierarchy, "hierarchy");
        Objects.requireNonNull(sourceText, "sourceText");
        Objects.requireNonNull(scope, "scope");
        supplied = supplied == null ? SuppliedLocalization.NONE : supplied;
        fields = List.copyOf(fields);
    }
}
