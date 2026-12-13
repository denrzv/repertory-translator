package com.github.denrzv.repertorytranslator.domain.memory;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EvidenceFlaggerTest {

    private final EvidenceFlagger flagger = new EvidenceFlagger();

    @Test
    void identicalLatinLabelHasTwoReasonsInNameOrder() {
        assertThat(flagger.assess("Sleep", "Sleep", false))
                .containsExactly(EvidenceFlag.IDENTICAL_TO_SOURCE, EvidenceFlag.NO_CYRILLIC);
    }

    @Test
    void homoglyphWordIsMixedScript() {
        assertThat(flagger.assess("Sleep", "сoн", false)).containsExactly(EvidenceFlag.MIXED_SCRIPT_WORD);
    }

    @Test
    void latinAbbreviationBesideRussianIsNotFlagged() {
        assertThat(flagger.assess("morning", "утром, a.m.", false)).isEmpty();
    }

    @Test
    void controlAndReplacementCharactersAreCorrupt() {
        assertThat(flagger.assess("x", "сон\tночью", false)).containsExactly(EvidenceFlag.CORRUPTED_TEXT);
        assertThat(flagger.assess("x", "сон�", false)).containsExactly(EvidenceFlag.CORRUPTED_TEXT);
    }

    @Test
    void quarantinedSource() {
        assertThat(flagger.assess("Sleep", "Сон", true)).containsExactly(EvidenceFlag.QUARANTINED_SOURCE);
        assertThat(flagger.version()).isEqualTo("tm-evidence-v1");
    }
}
