package com.github.denrzv.repertorytranslator.domain.glossary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class CandidateExtractorTest {

    @Test
    void wordsAreLetterDigitAndMarkRunsLowerCased() {
        assertThat(TermTokenizer.words("Stitching  pain, night")).containsExactly("stitching", "pain", "night");
        assertThat(TermTokenizer.words("Pain 2nd-day")).containsExactly("pain", "2nd", "day");
        assertThat(TermTokenizer.words("Café Über")).containsExactly("café", "über");
        assertThat(TermTokenizer.key(" Stitching   PAIN ")).isEqualTo("stitching pain");
    }

    @Test
    void frequenciesCountRowsOnce() {
        CandidateExtractor extractor = new CandidateExtractor(StopWords.of("en"), 3);
        extractor.add("stitching pain", true);
        extractor.add("Stitching pain, night", true);
        extractor.add("pain", true);
        extractor.add("pain, pain", false);

        List<TermCount> candidates = extractor.candidates(2, 200);

        assertThat(candidates).contains(new TermCount("pain", 1, 4, 3), new TermCount("stitching pain", 2, 2, 2),
                new TermCount("stitching", 1, 2, 2));
        assertThat(candidates).extracting(TermCount::term).doesNotContain("night", "pain night");
    }

    @Test
    void stopWordsAreNotAtTheEdges() {
        CandidateExtractor extractor = new CandidateExtractor(StopWords.of("en"), 3);
        for (int i = 0; i < 3; i++) {
            extractor.add("worse from motion", true);
        }
        assertThat(extractor.candidates(3, 200)).extracting(TermCount::term)
                .contains("worse from motion", "worse", "motion").doesNotContain("from motion", "worse from", "from");
    }

    @Test
    void orderingAndLimit() {
        CandidateExtractor extractor = new CandidateExtractor(StopWords.of("de"), 1);
        extractor.add("b a", true);
        extractor.add("b a", false);
        extractor.add("c", true);
        extractor.add("c", true);
        extractor.add("\uD835\uDD04", true);
        extractor.add("\uD835\uDD04", true);
        extractor.add("\uFF41", true);
        extractor.add("\uFF41", true);
        assertThat(extractor.candidates(2, 200)).extracting(TermCount::term)
                .containsExactly("c", "\uFF41", "\uD835\uDD04", "a", "b");
        assertThat(extractor.candidates(2, 2)).extracting(TermCount::term).containsExactly("c", "\uFF41");
        assertThatThrownBy(() -> new CandidateExtractor(StopWords.of("en"), 4))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(StopWords.listName("fr")).isEqualTo(StopWords.NONE);
        assertThat(StopWords.of("fr")).isEmpty();
    }

    @Test
    void containsMatchesWholeWordSequences() {
        List<String> words = TermTokenizer.words("Stitching pain, night");
        assertThat(CandidateExtractor.contains(words, "stitching pain")).isTrue();
        assertThat(CandidateExtractor.contains(words, "pain night")).isTrue();
        assertThat(CandidateExtractor.contains(words, "stitch")).isFalse();
    }
}
