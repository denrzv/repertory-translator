package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.glossary.TermTokenizer;
import java.util.Collections;
import java.util.List;

/**
 * Rule {@code term-match-v1}: a term matches a text when the term's words occur as a contiguous sequence in the
 * text's words, split and lower-cased as in {@code gloss-cand-v1}.
 */
public final class TermMatch {

    public static final String VERSION = "term-match-v1";

    private TermMatch() {
    }

    /** The words of a term; empty when it has no word. */
    public static List<String> words(String term) {
        return TermTokenizer.words(term);
    }

    /** Returns true when {@code termWords} (non-empty) occur contiguously in {@code textWords}. */
    public static boolean matches(List<String> textWords, List<String> termWords) {
        return !termWords.isEmpty() && Collections.indexOfSubList(textWords, termWords) >= 0;
    }
}
