package com.github.denrzv.repertorytranslator.domain.provider;

import com.github.denrzv.repertorytranslator.domain.planning.CodePointOrder;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * The DeepL glossary entry set of a request (rule {@code deepl-glossary-v2}): its source-to-target pairs sorted
 * by source term, their canonical TSV, the content digest over the DeepL language pair and the TSV, and the
 * derived name {@code repertory-} plus the first 32 hex digits of the digest. The name is a lookup hint only.
 * {@link #problem()} names why DeepL cannot hold the set, or is null.
 */
public record GlossaryEntrySet(String sourceLanguage, String targetLanguage, List<Pair> pairs, List<String> entryIds,
        String tsv, String contentDigest, String derivedName, String problem) {

    public static final String VERSION = "deepl-glossary-v2";
    public static final String NAME_PREFIX = "repertory-";
    public static final int MAX_TERM_BYTES = 1024;
    public static final long MAX_TSV_BYTES = 10L * 1024 * 1024;
    public static final String INVALID_TERM = "INVALID_TERM";
    public static final String DUPLICATE_SOURCE_TERM = "DUPLICATE_SOURCE_TERM";
    public static final String GLOSSARY_TOO_LARGE = "GLOSSARY_TOO_LARGE";
    public static final String LANGUAGE_PAIR_UNSUPPORTED = "LANGUAGE_PAIR_UNSUPPORTED";
    /** The glossary pairs verified for the adapter contract, as DeepL language codes. */
    public static final Set<String> PINNED_PAIRS = Set.of("EN>RU", "DE>RU");
    private static final int NAME_HEX_DIGITS = 32;

    /** One glossary entry as DeepL holds it. */
    public record Pair(String source, String target) {

        public Pair {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(target, "target");
        }

        String line() {
            return source + "\t" + target + "\n";
        }
    }

    public GlossaryEntrySet {
        pairs = List.copyOf(pairs);
        entryIds = List.copyOf(entryIds);
    }

    /** The DeepL language code of a plan language, such as {@code EN}. */
    public static String deeplLanguage(String language) {
        return language.toUpperCase(Locale.ROOT);
    }

    /** The entry set of the transmitted entries of a request in one language pair. */
    public static GlossaryEntrySet of(String sourceLanguage, String targetLanguage, List<EffectiveInput.Term> terms) {
        String source = deeplLanguage(sourceLanguage);
        String target = deeplLanguage(targetLanguage);
        List<EffectiveInput.Term> sorted = terms.stream()
                .sorted(Comparator.comparing(EffectiveInput.Term::sourceTerm, CodePointOrder.TEXT)
                        .thenComparing(EffectiveInput.Term::targetTerm, CodePointOrder.TEXT)
                        .thenComparing(EffectiveInput.Term::entryId, CodePointOrder.TEXT))
                .toList();
        List<Pair> pairs = sorted.stream().map(t -> new Pair(t.sourceTerm(), t.targetTerm())).toList();
        StringBuilder tsv = new StringBuilder();
        pairs.forEach(p -> tsv.append(p.line()));
        String text = tsv.toString();
        String digest = CanonicalEncoder.sha256().list(4).text(VERSION).text(source).text(target).text(text)
                .hexDigest();
        return new GlossaryEntrySet(source, target, pairs, sorted.stream().map(EffectiveInput.Term::entryId).toList(),
                text, digest, NAME_PREFIX + digest.substring(0, NAME_HEX_DIGITS), problem(source, target, pairs, text));
    }

    /** Whether DeepL can hold the set. */
    public boolean representable() {
        return problem == null;
    }

    public int size() {
        return pairs.size();
    }

    /** Parses DeepL's TSV entries strictly into pairs; a malformed line gives an empty result. */
    public static java.util.Optional<List<Pair>> parseTsv(String tsv) {
        List<Pair> parsed = new java.util.ArrayList<>();
        if (tsv.isEmpty()) {
            return java.util.Optional.of(parsed);
        }
        String body = tsv.endsWith("\n") ? tsv.substring(0, tsv.length() - 1) : tsv;
        for (String line : body.split("\n", -1)) {
            String clean = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            int tab = clean.indexOf('\t');
            if (tab < 0 || clean.indexOf('\t', tab + 1) >= 0) {
                return java.util.Optional.empty();
            }
            parsed.add(new Pair(clean.substring(0, tab), clean.substring(tab + 1)));
        }
        return java.util.Optional.of(parsed);
    }

    /** Whether retrieved pairs equal this set exactly, without trimming or case folding, in any order. */
    public boolean sameContent(List<Pair> retrieved) {
        return retrieved.size() == pairs.size() && new HashSet<>(retrieved).equals(new HashSet<>(pairs));
    }

    private static String problem(String source, String target, List<Pair> pairs, String tsv) {
        if (pairs.stream().anyMatch(p -> !validTerm(p.source()) || !validTerm(p.target()))) {
            return INVALID_TERM;
        }
        Set<String> sources = new HashSet<>();
        if (pairs.stream().anyMatch(p -> !sources.add(p.source()))) {
            return DUPLICATE_SOURCE_TERM;
        }
        if (tsv.getBytes(StandardCharsets.UTF_8).length > MAX_TSV_BYTES) {
            return GLOSSARY_TOO_LARGE;
        }
        return PINNED_PAIRS.contains(source + ">" + target) ? null : LANGUAGE_PAIR_UNSUPPORTED;
    }

    /** A term DeepL accepts: non-empty, no surrounding whitespace, no control or line separator, ≤ 1,024 bytes. */
    static boolean validTerm(String term) {
        if (term.isEmpty() || term.getBytes(StandardCharsets.UTF_8).length > MAX_TERM_BYTES) {
            return false;
        }
        if (blank(term.codePointAt(0)) || blank(term.codePointBefore(term.length()))) {
            return false;
        }
        return term.codePoints().noneMatch(c -> Character.getType(c) == Character.CONTROL
                || c == ' ' || c == ' ');
    }

    private static boolean blank(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }

    @Override
    public String toString() {
        return "GlossaryEntrySet[" + sourceLanguage + ">" + targetLanguage + ", entries=" + pairs.size()
                + ", contentDigest=" + contentDigest + ", problem=" + problem + "]";
    }
}
