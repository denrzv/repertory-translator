package com.github.denrzv.repertorytranslator.domain.glossary;

import com.github.denrzv.repertorytranslator.domain.memory.MatchResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Counts glossary candidates by rule {@code gloss-cand-v1} (design D6) in one pass over rows: contiguous
 * sequences of 1 to {@code maxWords} words that neither start nor end with a stop word, each counted once per
 * row.
 */
public final class CandidateExtractor {

    /** The rule version. */
    public static final String VERSION = "gloss-cand-v1";

    private final Set<String> stopWords;
    private final int maxWords;
    private final Map<String, long[]> counts = new HashMap<>();

    public CandidateExtractor(Set<String> stopWords, int maxWords) {
        if (maxWords < 1 || maxWords > 3) {
            throw new IllegalArgumentException("max words must be 1, 2 or 3");
        }
        this.stopWords = Set.copyOf(stopWords);
        this.maxWords = maxWords;
    }

    /** Counts the terms of one eligible row; {@code gap} is true when it has no supplied label. */
    public void add(String sourceText, boolean gap) {
        for (String term : terms(TermTokenizer.words(sourceText))) {
            long[] count = counts.computeIfAbsent(term, k -> new long[2]);
            count[0]++;
            if (gap) {
                count[1]++;
            }
        }
    }

    /** The distinct terms of a word list. */
    public Set<String> terms(List<String> words) {
        Set<String> terms = new HashSet<>();
        for (int start = 0; start < words.size(); start++) {
            if (stopWords.contains(words.get(start))) {
                continue;
            }
            for (int end = start; end < Math.min(words.size(), start + maxWords); end++) {
                if (!stopWords.contains(words.get(end))) {
                    terms.add(String.join(" ", words.subList(start, end + 1)));
                }
            }
        }
        return terms;
    }

    /**
     * Returns the terms with frequency of at least {@code minFrequency}, by descending gap frequency, then
     * descending frequency, then term in code-point order, cut to {@code limit}.
     */
    public List<TermCount> candidates(long minFrequency, int limit) {
        List<TermCount> candidates = new ArrayList<>();
        counts.forEach((term, count) -> {
            if (count[0] >= minFrequency) {
                candidates.add(new TermCount(term, term.split(" ").length, count[0], count[1]));
            }
        });
        candidates.sort(Comparator.comparingLong(TermCount::gapFrequency).reversed()
                .thenComparing(Comparator.comparingLong(TermCount::frequency).reversed())
                .thenComparing(TermCount::term, MatchResolver::compareCodePoints));
        return candidates.size() > limit ? List.copyOf(candidates.subList(0, limit)) : List.copyOf(candidates);
    }

    /** Returns true when {@code words} contains the term's words as a contiguous sequence. */
    public static boolean contains(List<String> words, String term) {
        List<String> termWords = List.of(term.split(" "));
        return java.util.Collections.indexOfSubList(words, termWords) >= 0;
    }
}
