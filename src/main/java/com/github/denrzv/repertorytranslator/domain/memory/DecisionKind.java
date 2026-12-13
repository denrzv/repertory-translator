package com.github.denrzv.repertorytranslator.domain.memory;

import java.util.Locale;

/** A manual evidence decision. */
public enum DecisionKind {
    REJECT,
    FLAG,
    CLEAR;

    /** Parses the command spelling {@code reject}, {@code flag} or {@code clear}. */
    public static DecisionKind parse(String text) {
        return valueOf(text.toUpperCase(Locale.ROOT));
    }
}
