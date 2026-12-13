package com.github.denrzv.repertorytranslator.domain.planning;

import java.util.Locale;

/** The order of non-memory items: path coverage rounds, or source order. */
public enum Priority {
    PATH_COVERAGE,
    SOURCE;

    public String optionName() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static Priority parse(String text) {
        for (Priority priority : values()) {
            if (priority.optionName().equals(text)) {
                return priority;
            }
        }
        throw new IllegalArgumentException("invalid priority " + text + ": expected path-coverage or source");
    }
}
