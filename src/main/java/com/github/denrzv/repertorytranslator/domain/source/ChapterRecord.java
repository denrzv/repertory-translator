package com.github.denrzv.repertorytranslator.domain.source;

import java.util.List;
import java.util.Objects;

/** A source chapter with its display name and supplied Russian name, both verbatim. */
public record ChapterRecord(long sourcePosition, NativeId nativeId, String name, String suppliedNameRu,
        String scope, List<Field> fields) {

    public ChapterRecord {
        Objects.requireNonNull(nativeId, "nativeId");
        Objects.requireNonNull(scope, "scope");
        fields = List.copyOf(fields);
    }
}
