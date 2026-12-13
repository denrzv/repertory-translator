package com.github.denrzv.repertorytranslator.domain.planning;

import java.util.Locale;

/** The plan mode. */
public enum Mode {
    FILL_MISSING,
    TRANSLATE_ALL;

    /** The option spelling, such as {@code fill-missing}. */
    public String optionName() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** Parses {@code fill-missing} or {@code translate-all}. */
    public static Mode parse(String text) {
        for (Mode mode : values()) {
            if (mode.optionName().equals(text)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("invalid mode " + text + ": expected fill-missing or translate-all");
    }
}
