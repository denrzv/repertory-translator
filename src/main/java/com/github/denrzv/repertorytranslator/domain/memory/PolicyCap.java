package com.github.denrzv.repertorytranslator.domain.memory;

import java.util.Locale;

/**
 * The strongest decision evidence of a class may support: {@code NONE} adds no restriction (it is not
 * unconditional reuse), {@code SUGGESTION} and {@code HINT} cap the decision.
 */
public enum PolicyCap {
    NONE,
    SUGGESTION,
    HINT;

    /** Parses {@code none}, {@code suggestion} or {@code hint}. */
    public static PolicyCap parse(String text) {
        for (PolicyCap cap : values()) {
            if (cap.name().toLowerCase(Locale.ROOT).equals(text)) {
                return cap;
            }
        }
        throw new IllegalArgumentException("invalid cap " + text + ": expected none, suggestion or hint");
    }

    /** Returns true when evidence with this cap may support a {@code SUGGESTION}. */
    public boolean allowsSuggestion() {
        return this != HINT;
    }
}
