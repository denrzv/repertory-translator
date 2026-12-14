package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Locale;

/** The provider adapters of M4. */
public enum ProviderName {
    MOCK,
    DEEPL,
    OPENAI;

    /** The command-line and settings spelling, such as {@code deepl}. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @throws IllegalArgumentException for any other name
     */
    public static ProviderName parse(String text) {
        for (ProviderName name : values()) {
            if (name.id().equals(text)) {
                return name;
            }
        }
        throw new IllegalArgumentException("unknown provider " + text + ": expected mock, deepl or openai");
    }
}
