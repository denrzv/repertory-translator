package com.github.denrzv.repertorytranslator.domain.memory;

import java.util.Locale;

/**
 * The {@code upstream-v1} class of a literal upstream tag: its last white-space-separated token, compared
 * case-insensitively. It is reported apart from the computed match tier and the quality state.
 */
public enum UpstreamClass {
    PATH,
    PARENT_TEXT,
    TEXT,
    UNRECOGNIZED,
    MISSING;

    /** The classification rule version. */
    public static final String VERSION = "upstream-v1";

    public static UpstreamClass classify(String tag) {
        String normalized = tag == null ? "" : MatchText.normalize(tag);
        if (normalized.isEmpty()) {
            return MISSING;
        }
        String token = normalized.substring(normalized.lastIndexOf(' ') + 1).toLowerCase(Locale.ROOT);
        return switch (token) {
            case "path" -> PATH;
            case "parent+text" -> PARENT_TEXT;
            case "text" -> TEXT;
            default -> UNRECOGNIZED;
        };
    }

    /** The lower-case option spelling, such as {@code parent_text}. */
    public String optionName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
