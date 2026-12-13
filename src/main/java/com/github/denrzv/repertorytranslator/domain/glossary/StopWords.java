package com.github.denrzv.repertorytranslator.domain.glossary;

import java.util.Map;
import java.util.Set;

/**
 * The fixed stop-word lists of {@code gloss-cand-v1} for {@code en} and {@code de}. Any change requires a new rule
 * version. Other source languages have no stop words.
 */
public final class StopWords {

    /** The reported stop-word list name for a language without a list. */
    public static final String NONE = "none";

    private static final Map<String, Set<String>> LISTS = Map.of(
            "en", Set.of("a", "about", "above", "after", "again", "against", "all", "also", "an", "and", "any",
                    "as", "at", "be", "before", "below", "between", "both", "but", "by", "during", "each", "etc",
                    "for", "from", "if", "in", "into", "is", "it", "its", "of", "on", "or", "other", "out", "over",
                    "same", "so", "than", "that", "the", "then", "there", "this", "through", "to", "under", "until",
                    "up", "when", "while", "with", "without"),
            "de", Set.of("ab", "am", "an", "auch", "auf", "aus", "bei", "beim", "bis", "das", "dem", "den", "der",
                    "des", "die", "durch", "ein", "eine", "einem", "einen", "einer", "eines", "für", "im", "in",
                    "ist", "mit", "nach", "nicht", "oder", "ohne", "seit", "über", "um", "und", "unter", "usw",
                    "vom", "von", "vor", "während", "wenn", "zu", "zum", "zur"));

    private StopWords() {
    }

    public static Set<String> of(String language) {
        return LISTS.getOrDefault(language, Set.of());
    }

    /** The name of the list used for a language: the language itself, or {@link #NONE}. */
    public static String listName(String language) {
        return LISTS.containsKey(language) ? language : NONE;
    }
}
