package com.github.denrzv.repertorytranslator.domain.provider;

import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.term;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The DeepL glossary entry set (deepl-glossary-v2). */
class GlossaryEntrySetTest {

    @Test
    void equalEntrySets() {
        GlossaryEntrySet a = GlossaryEntrySet.of("en", "ru",
                List.of(term("g2", "stitching pain", "колющая боль"), term("g1", "burning", "жгучая")));
        GlossaryEntrySet b = GlossaryEntrySet.of("en", "ru",
                List.of(term("g1", "burning", "жгучая"), term("g2", "stitching pain", "колющая боль")));
        assertThat(a.tsv()).isEqualTo(b.tsv()).isEqualTo("burning\tжгучая\nstitching pain\tколющая боль\n");
        assertThat(a.contentDigest()).isEqualTo(b.contentDigest());
        assertThat(a.derivedName()).isEqualTo(b.derivedName()).startsWith("repertory-").hasSize(42);
        assertThat(a.representable()).isTrue();
        assertThat(a.sourceLanguage()).isEqualTo("EN");
    }

    @Test
    void conflictingSourceTerms() {
        assertThat(GlossaryEntrySet.of("en", "ru", List.of(term("g1", "stitching pain", "колющая боль"),
                term("g2", "stitching pain", "колотье"))).problem()).isEqualTo(GlossaryEntrySet.DUPLICATE_SOURCE_TERM);
    }

    @Test
    void termWithTrailingWhitespace() {
        assertThat(problem("burning ", "жгучая")).isEqualTo(GlossaryEntrySet.INVALID_TERM);
        assertThat(problem(" burning", "жгучая")).isEqualTo(GlossaryEntrySet.INVALID_TERM);
        assertThat(problem("burning", "жгучая ")).isEqualTo(GlossaryEntrySet.INVALID_TERM);
        assertThat(problem("", "жгучая")).isEqualTo(GlossaryEntrySet.INVALID_TERM);
        assertThat(problem("burn\ting", "жгучая")).isEqualTo(GlossaryEntrySet.INVALID_TERM);
        assertThat(problem("burn ing", "жгучая")).isEqualTo(GlossaryEntrySet.INVALID_TERM);
        assertThat(problem("b".repeat(1025), "жгучая")).isEqualTo(GlossaryEntrySet.INVALID_TERM);
        assertThat(problem("b".repeat(1024), "жгучая")).isNull();
    }

    @Test
    void unsupportedPairAndSize() {
        assertThat(GlossaryEntrySet.of("fr", "ru", List.of(term("g1", "brûlure", "жжение"))).problem())
                .isEqualTo(GlossaryEntrySet.LANGUAGE_PAIR_UNSUPPORTED);
        assertThat(GlossaryEntrySet.of("de", "ru", List.of(term("g1", "Brennen", "жжение"))).problem()).isNull();
    }

    @Test
    void contentComparisonIsExact() {
        GlossaryEntrySet set = GlossaryEntrySet.of("en", "ru", List.of(term("g1", "burning", "жгучая")));
        assertThat(set.sameContent(GlossaryEntrySet.parseTsv("burning\tжгучая\n").orElseThrow())).isTrue();
        assertThat(set.sameContent(GlossaryEntrySet.parseTsv("burning\tЖгучая").orElseThrow())).isFalse();
        assertThat(set.sameContent(GlossaryEntrySet.parseTsv("burning \tжгучая").orElseThrow())).isFalse();
        assertThat(GlossaryEntrySet.parseTsv("burning")).isEmpty();
        assertThat(GlossaryEntrySet.parseTsv("a\tb\tc")).isEmpty();
    }

    private static String problem(String source, String target) {
        return GlossaryEntrySet.of("en", "ru", List.of(term("g1", source, target))).problem();
    }
}
