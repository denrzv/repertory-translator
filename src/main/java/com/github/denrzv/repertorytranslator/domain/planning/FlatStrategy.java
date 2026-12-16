package com.github.denrzv.repertorytranslator.domain.planning;

import java.util.Locale;

/** How a flat-path row is translated: its whole path, or its derived segment under its parent path. */
public enum FlatStrategy {
    PATH,
    SEGMENTS;

    /** The option spelling, such as {@code path} or {@code segments}. */
    public String optionName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Parses {@code path} or {@code segments}. */
    public static FlatStrategy parse(String text) {
        for (FlatStrategy strategy : values()) {
            if (strategy.optionName().equals(text)) {
                return strategy;
            }
        }
        throw new IllegalArgumentException("invalid flat strategy " + text + ": expected path or segments");
    }
}
