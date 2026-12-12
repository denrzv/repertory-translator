package com.github.denrzv.repertorytranslator.domain.coverage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextTest {

    @Test
    void whitespaceOnlyValuesAreBlank() {
        assertThat(Text.isBlank(null)).isTrue();
        assertThat(Text.isBlank("")).isTrue();
        assertThat(Text.isBlank("   ")).isTrue();
        assertThat(Text.isBlank(" ")).as("no-break space").isTrue();
        assertThat(Text.isBlank("\t\n 　\u0085")).isTrue();
        assertThat(Text.isBlank(" a ")).isFalse();
        assertThat(Text.isBlank("​")).as("zero width space is not White_Space").isFalse();
    }

    @Test
    void countsCodePointsNotUtf16Units() {
        assertThat(Text.codePoints("A𝔄")).isEqualTo(2);
        assertThat(Text.codePoints("Weather")).isEqualTo(7);
        assertThat(Text.codePoints(null)).isZero();
    }
}
