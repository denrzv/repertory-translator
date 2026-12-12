package com.github.denrzv.repertorytranslator.domain.source;

import java.util.regex.Pattern;

/** A dataset identifier: lowercase letters, digits and hyphens, starting with a letter or digit, at most 63. */
public record DatasetId(String value) {

    private static final Pattern PATTERN = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");

    public DatasetId {
        if (value == null || !PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("invalid dataset ID: it must match " + PATTERN.pattern());
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
