package com.github.denrzv.repertorytranslator.domain.source;

import java.util.List;
import java.util.Objects;

/** A verbatim record of an untranslatable reference table, such as remedies, authors, notes or images. */
public record ReferenceRecord(String tableName, long sourcePosition, List<Field> fields) {

    public ReferenceRecord {
        Objects.requireNonNull(tableName, "tableName");
        fields = List.copyOf(fields);
    }
}
