package com.github.denrzv.repertorytranslator.domain.source;

import java.util.Locale;

/** One rights decision. {@code UNKNOWN} is treated as not permitted. */
public enum RightsDecision {
    PERMITTED,
    DENIED,
    UNKNOWN;

    /** Returns true only for {@link #PERMITTED}. */
    public boolean permitted() {
        return this == PERMITTED;
    }

    /** Parses {@code permitted}, {@code denied} or {@code unknown}. */
    public static RightsDecision parse(String text) {
        for (RightsDecision decision : values()) {
            if (decision.name().toLowerCase(Locale.ROOT).equals(text)) {
                return decision;
            }
        }
        throw new IllegalArgumentException("invalid rights value: expected permitted, denied or unknown");
    }
}
