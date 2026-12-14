package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Objects;

/** A provider credential. Its text form never shows the value. */
public record Credential(String value) {

    public Credential {
        Objects.requireNonNull(value, "value");
        if (value.isEmpty()) {
            throw new IllegalArgumentException("an empty credential is not a credential");
        }
    }

    @Override
    public String toString() {
        return "Credential[redacted]";
    }
}
