package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.memory.MatchText;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Rule {@code gloss-apply-v1}: an approved entry applies to a row when the language pair matches, its dataset is
 * absent or equal, its chapter context is absent or equals the row's root source text (both case-folded
 * {@code tm-key-v1} keys; a {@code FLAT} row never matches a chapter context) and its term matches the row under
 * {@code term-match-v1}. Entries are indexed by the first word of the term.
 */
public final class GlossaryApplicability {

    public static final String VERSION = "gloss-apply-v1";

    private final Map<String, List<Indexed>> byFirstWord = new HashMap<>();

    private record Indexed(GlossaryEntry entry, List<String> words, String context) {
    }

    /**
     * @param entries the entries active at the pinned version
     * @param dataset the row's dataset
     */
    public GlossaryApplicability(List<GlossaryEntry> entries, String sourceLanguage, String targetLanguage,
            String dataset) {
        for (GlossaryEntry entry : entries) {
            List<String> words = TermMatch.words(entry.sourceTerm());
            if (words.isEmpty() || !entry.sourceLanguage().equals(sourceLanguage)
                    || !entry.targetLanguage().equals(targetLanguage)
                    || (entry.dataset() != null && !entry.dataset().equals(dataset))) {
                continue;
            }
            byFirstWord.computeIfAbsent(words.getFirst(), k -> new ArrayList<>())
                    .add(new Indexed(entry, words, contextKey(entry.chapterContext())));
        }
    }

    /** The case-folded {@code tm-key-v1} key of a chapter context or root text, or null. */
    public static String contextKey(String text) {
        return text == null ? null : MatchText.normalize(text).toLowerCase(Locale.ROOT);
    }

    /**
     * The entries that apply to a row, sorted by entry ID in code-point order.
     *
     * @param words the row's {@code TermTokenizer} words
     * @param rootText the root source text of a {@code RESOLVED} row (itself at a root); ignored for flat rows
     */
    public List<GlossaryEntry> applicable(List<String> words, PathKind kind, String rootText) {
        if (byFirstWord.isEmpty()) {
            return List.of();
        }
        String root = kind == PathKind.RESOLVED ? contextKey(rootText) : null;
        List<GlossaryEntry> found = new ArrayList<>();
        for (String word : new java.util.LinkedHashSet<>(words)) {
            for (Indexed indexed : byFirstWord.getOrDefault(word, List.of())) {
                if (contextMatches(indexed.context(), kind, root) && TermMatch.matches(words, indexed.words())) {
                    found.add(indexed.entry());
                }
            }
        }
        found.sort(Comparator.comparing(GlossaryEntry::entryId, CodePointOrder.TEXT));
        return List.copyOf(found);
    }

    private static boolean contextMatches(String context, PathKind kind, String root) {
        if (context == null) {
            return true;
        }
        return kind == PathKind.RESOLVED && Objects.equals(context, root);
    }
}
