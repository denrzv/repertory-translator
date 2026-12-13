package com.github.denrzv.repertorytranslator.domain.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class IdentityTest {

    private static final String EN = "en";
    private static final String RU = "ru";
    private static final String NIGHT = "night";
    private static final List<String> CONTEXT = List.of("Sleep", "restless");
    private static final String UNIT_GOLDEN = "f2b92ab31eecefc8dcf14968f7ccad1a12a1c48c946ef1c07d24ee957bc95460";
    private static final String INPUT_GOLDEN = "32b2312b5cb2e17145ccd6b3de75aec429646a5a15b46a6917400c29c9c5d15e";

    private static TranslationUnit unit(String text) {
        return TranslationUnit.of(EN, RU, Strategy.TREE_LABEL, CONTEXT, text);
    }

    @Test
    void pinnedUnitId() {
        assertThat(unit(NIGHT).unitId()).isEqualTo(UNIT_GOLDEN);
    }

    @Test
    void verbatimTextsChangeTheUnit() {
        String id = unit(NIGHT).unitId();
        assertThat(unit("Night").unitId()).isNotEqualTo(id);
        assertThat(unit("night ").unitId()).isNotEqualTo(id);
        assertThat(TranslationUnit.of(EN, RU, Strategy.TREE_LABEL, List.of("Sleep", "restless "), NIGHT).unitId())
                .isNotEqualTo(id);
        assertThat(TranslationUnit.of(EN, RU, Strategy.FLAT_PATH, CONTEXT, NIGHT).context()).isEmpty();
        assertThatThrownBy(() -> new TranslationUnit("x", EN, RU, Strategy.FLAT_PATH, CONTEXT, NIGHT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(unit("A𝔄").sourceCodePoints()).isEqualTo(2);
        assertThat(unit(NIGHT).contextCodePoints()).isEqualTo(13);
    }

    private static final EffectiveInput.Term TERM = new EffectiveInput.Term("g1", "stitching pain", "колющая боль");

    @Test
    void pinnedEffectiveInputId() {
        String unitId = unit(NIGHT).unitId();
        assertThat(EffectiveInput.of(unitId, List.of(TERM), List.of("ночью")).effectiveInputId())
                .isEqualTo(INPUT_GOLDEN);
    }

    @Test
    void sameUnitDifferentGlossaryVersion() {
        String unitId = unit("stitching pain").unitId();
        EffectiveInput none = EffectiveInput.of(unitId, List.of(), List.of());
        EffectiveInput withEntry = EffectiveInput.of(unitId, List.of(TERM), List.of());
        assertThat(withEntry.unitId()).isEqualTo(none.unitId());
        assertThat(withEntry.effectiveInputId()).isNotEqualTo(none.effectiveInputId());
        assertThat(EffectiveInput.of(unitId, List.of(), List.of("x")).effectiveInputId())
                .isNotEqualTo(none.effectiveInputId());
    }

    @Test
    void sharedEffectiveInputAndComponents() {
        String unitId = unit(NIGHT).unitId();
        EffectiveInput.Term other = new EffectiveInput.Term("g0", "drawing", "тянущая");
        EffectiveInput first = EffectiveInput.of(unitId, List.of(TERM, other), List.of("ночью"));
        EffectiveInput second = EffectiveInput.of(unitId, List.of(other, TERM), List.of("ночью"));
        assertThat(second.effectiveInputId()).isEqualTo(first.effectiveInputId());
        assertThat(first.glossary()).extracting(EffectiveInput.Term::entryId).containsExactly("g0", "g1");
        EffectiveInput glossary = EffectiveInput.of(unitId, List.of(other), List.of("ночью"));
        assertThat(glossary.glossaryCodePoints()).isEqualTo(14);
        assertThat(glossary.hintCodePoints()).isEqualTo(5);
    }

    @Test
    void contextHashCoversEligibility() {
        DispatchEligibility.Values eligible = DispatchEligibility.of(Route.PROVIDER, false, true, true);
        DispatchEligibility.Values blocked = DispatchEligibility.of(Route.PROVIDER, false, false, true);
        String a = ContextHash.of("u", "e", List.of("g2", "g1"), "HINT", "TEXT", "d", eligible);
        assertThat(ContextHash.of("u", "e", List.of("g1", "g2"), "HINT", "TEXT", "d", eligible)).isEqualTo(a);
        assertThat(ContextHash.of("u", "e", List.of("g1", "g2"), "HINT", "TEXT", "d", blocked)).isNotEqualTo(a);
        assertThat(ContextHash.of("u", "e2", List.of("g1", "g2"), "HINT", "TEXT", "d", eligible)).isNotEqualTo(a);
    }
}
