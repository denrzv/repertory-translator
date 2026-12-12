package com.github.denrzv.repertorytranslator.domain.source;

import java.util.Objects;

/** One named source column or record field with its typed value. */
public record Field(String name, TypedValue value) {

    public Field {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
    }
}
