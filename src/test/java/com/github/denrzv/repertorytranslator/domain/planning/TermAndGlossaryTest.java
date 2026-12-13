package com.github.denrzv.repertorytranslator.domain.planning;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.List;
import org.junit.jupiter.api.Test;

class TermAndGlossaryTest {

    private static final String EN = "en";
    private static final String RU = "ru";
    private static final String DRAWING = "drawing";

    private static boolean matches(String text, String term) {
        return TermMatch.matches(TermMatch.words(text), TermMatch.words(term));
    }

    @Test
    void caseInsensitiveWordSequence() {
        assertThat(matches("Stitching pain, night", "stitching PAIN")).isTrue();
        assertThat(matches("pain stitching", "stitching PAIN")).isFalse();
        assertThat(matches("stitchingpain", "stitching PAIN")).isFalse();
    }

    @Test
    void termEdgeCases() {
        assertThat(matches("pain; (stitching)", "pain stitching")).isTrue();
        assertThat(matches("Café noir", "café")).isTrue();
        assertThat(matches("𝔄bc pain", "𝔄bc")).isTrue();
        assertThat(TermMatch.words("--")).isEmpty();
        assertThat(TermMatch.matches(List.of("a"), List.of())).isFalse();
    }

    private static GlossaryEntry entry(String id, String term, String dataset, String context) {
        return new GlossaryEntry(id, EN, RU, term, "тянущая", dataset, context, null, 1, null, null);
    }

    @Test
    void chapterScopedEntry() {
        GlossaryApplicability applicability = new GlossaryApplicability(
                List.of(entry("g1", DRAWING, null, "back")), EN, RU, "a");
        List<String> words = TermMatch.words(DRAWING);
        assertThat(applicability.applicable(words, PathKind.RESOLVED, "Back")).hasSize(1);
        assertThat(applicability.applicable(words, PathKind.RESOLVED, "Head")).isEmpty();
        assertThat(applicability.applicable(words, PathKind.FLAT, "Back")).isEmpty();
    }

    @Test
    void datasetLanguageAndOrder() {
        GlossaryApplicability applicability = new GlossaryApplicability(List.of(entry("g2", DRAWING, null, null),
                entry("g10", "drawing pain", null, null), entry("g3", DRAWING, "b", null),
                new GlossaryEntry("g4", EN, "de", DRAWING, "ziehend", null, null, null, 1, null, null)), EN, RU,
                "a");
        List<GlossaryEntry> found = applicability.applicable(TermMatch.words("Drawing pain"), PathKind.FLAT, null);
        assertThat(found).extracting(GlossaryEntry::entryId).containsExactly("g10", "g2");
    }
}
