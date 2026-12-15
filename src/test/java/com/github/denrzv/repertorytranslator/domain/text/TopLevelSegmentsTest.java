package com.github.denrzv.repertorytranslator.domain.text;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class TopLevelSegmentsTest {

    @Test
    void splitsAtTopLevelCommasAndTrimsSegments() {
        assertThat(TopLevelSegments.split(" Sleep , deep ,  during "))
                .containsExactly("Sleep", "deep", "during");
    }

    @Test
    void ignoresCommasInsideParentheses() {
        assertThat(TopLevelSegments.split("Sleep, chill (mania-a-potu), during"))
                .containsExactly("Sleep", "chill (mania-a-potu)", "during");
        assertThat(TopLevelSegments.split("Sleep, chill (mania-a-potu, night), during"))
                .containsExactly("Sleep", "chill (mania-a-potu, night)", "during");
    }

    @Test
    void tracksNestedParentheses() {
        assertThat(TopLevelSegments.split("Sleep (deep (night, morning), day), during"))
                .containsExactly("Sleep (deep (night, morning), day)", "during");
    }

    @Test
    void returnsOneSegmentWithoutTopLevelCommas() {
        assertThat(TopLevelSegments.split("Sleep")).containsExactly("Sleep");
        assertThat(TopLevelSegments.split("Sleep (deep, night)")).containsExactly("Sleep (deep, night)");
    }

    @Test
    void preservesEmptySegments() {
        assertThat(TopLevelSegments.split("")).containsExactly("");
        assertThat(TopLevelSegments.split(", ")).containsExactly("", "");
        assertThat(TopLevelSegments.split("Sleep,, during,")).containsExactly("Sleep", "", "during", "");
    }

    @Test
    void unbalancedClosingParenthesisDoesNotMakeDepthNegative() {
        assertThat(TopLevelSegments.split("Sleep), deep")).containsExactly("Sleep)", "deep");
        assertThat(TopLevelSegments.split("Sleep (deep)), night, day"))
                .containsExactly("Sleep (deep))", "night", "day");
        assertThat(TopLevelSegments.split("Sleep (deep, night")).containsExactly("Sleep (deep, night");
    }

    @Test
    void resultIsImmutable() {
        List<String> segments = TopLevelSegments.split("Sleep, deep");
        assertThat(segments).isUnmodifiable();
    }
}
