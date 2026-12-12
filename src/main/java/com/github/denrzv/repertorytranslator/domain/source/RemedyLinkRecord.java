package com.github.denrzv.repertorytranslator.domain.source;

import java.util.List;
import java.util.Objects;

/** One remedy link row, kept verbatim and never deduplicated. Remedy and author codes are not resolved. */
public record RemedyLinkRecord(long sourcePosition, NativeId rubricNativeId, TypedValue remedyNativeId,
        TypedValue grade, TypedValue authorCode, TypedValue flags, List<Field> fields) {

    public RemedyLinkRecord {
        Objects.requireNonNull(rubricNativeId, "rubricNativeId");
        Objects.requireNonNull(remedyNativeId, "remedyNativeId");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(authorCode, "authorCode");
        Objects.requireNonNull(flags, "flags");
        fields = List.copyOf(fields);
    }
}
