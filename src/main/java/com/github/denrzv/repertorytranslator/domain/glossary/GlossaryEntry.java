package com.github.denrzv.repertorytranslator.domain.glossary;

import java.util.Objects;

/**
 * An approved glossary entry: the owner's terminology decision for a language pair, optionally constrained to a
 * dataset and a chapter context (a root source text). It is never memory evidence. {@code retiredInVersion} is
 * null while active.
 */
public record GlossaryEntry(String entryId, String sourceLanguage, String targetLanguage, String sourceTerm,
        String targetTerm, String dataset, String chapterContext, String note, int approvedInVersion,
        Integer retiredInVersion, String retirementReason) {

    public GlossaryEntry {
        Objects.requireNonNull(entryId, "entryId");
        Objects.requireNonNull(sourceLanguage, "sourceLanguage");
        Objects.requireNonNull(targetLanguage, "targetLanguage");
        Objects.requireNonNull(sourceTerm, "sourceTerm");
        Objects.requireNonNull(targetTerm, "targetTerm");
    }

    /** The case-folded {@code tm-key-v1} key of a source term. */
    public static String termKey(String term) {
        return com.github.denrzv.repertorytranslator.domain.memory.MatchText.normalize(term)
                .toLowerCase(java.util.Locale.ROOT);
    }

    /** The {@code tm-key-v1} key of a chapter context, or null. */
    public static String contextKey(String context) {
        return context == null ? null
                : com.github.denrzv.repertorytranslator.domain.memory.MatchText.normalize(context);
    }

    /** Returns true when the entry is active at {@code version}. */
    public boolean activeAt(int version) {
        return approvedInVersion <= version && (retiredInVersion == null || retiredInVersion > version);
    }
}
