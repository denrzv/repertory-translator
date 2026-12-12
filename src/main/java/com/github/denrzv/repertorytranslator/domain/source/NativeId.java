package com.github.denrzv.repertorytranslator.domain.source;

import java.util.Objects;

/** A native identifier as the source holds it. It is a source value, never a key (ADR-003). */
public record NativeId(TypedValue value) {

    public NativeId {
        Objects.requireNonNull(value, "value");
        if (value.isNull()) {
            throw new IllegalArgumentException("a native ID cannot be NULL");
        }
    }

    /** Returns the native ID for {@code value}, or null when the value is NULL. */
    public static NativeId ofNullable(TypedValue value) {
        return value == null || value.isNull() ? null : new NativeId(value);
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
