package com.github.denrzv.repertorytranslator.domain.glossary;

import com.github.denrzv.repertorytranslator.domain.memory.MatchText;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Splits text into words for {@code gloss-cand-v1}: maximal runs of letters, digits and combining marks of the
 * {@code tm-key-v1}-normalized text, lower-cased with {@link Locale#ROOT}.
 */
public final class TermTokenizer {

    private TermTokenizer() {
    }

    public static List<String> words(String text) {
        String normalized = MatchText.normalize(text);
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < normalized.length(); ) {
            int codePoint = normalized.codePointAt(i);
            i += Character.charCount(codePoint);
            if (isWordPart(codePoint)) {
                word.appendCodePoint(codePoint);
            } else if (!word.isEmpty()) {
                words.add(word.toString().toLowerCase(Locale.ROOT));
                word.setLength(0);
            }
        }
        if (!word.isEmpty()) {
            words.add(word.toString().toLowerCase(Locale.ROOT));
        }
        return words;
    }

    /** The key of a term: its words joined by one space. */
    public static String key(String text) {
        return String.join(" ", words(text));
    }

    private static boolean isWordPart(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isLetterOrDigit(codePoint) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }
}
