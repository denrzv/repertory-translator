package com.github.denrzv.repertorytranslator.domain.source;

import java.util.Objects;

/** A snapshot-scoped row key, unique within one snapshot and meaningless across snapshots (ADR-003). */
public record RowKey(String value) implements Comparable<RowKey> {

    public RowKey {
        Objects.requireNonNull(value, "value");
    }

    @Override
    public int compareTo(RowKey other) {
        return value.compareTo(other.value);
    }

    @Override
    public String toString() {
        return value;
    }
}
