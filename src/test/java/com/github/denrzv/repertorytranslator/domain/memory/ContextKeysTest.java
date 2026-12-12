package com.github.denrzv.repertorytranslator.domain.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.List;
import org.junit.jupiter.api.Test;

class ContextKeysTest {

    private static final String EN = "en";

    @Test
    void normalizationIsNfcTrimmedAndCollapsedWithoutCaseFolding() {
        assertThat(MatchText.normalize("Café  restless ")).isEqualTo("Café restless");
        assertThat(MatchText.normalize(" a\tb　")).isEqualTo("a b");
        assertThat(MatchText.normalize("Morning")).isNotEqualTo(MatchText.normalize("morning"));
        assertThat(MatchText.normalize("   ")).isEmpty();
    }

    @Test
    void decomposedAndPrecomposedTextsShareKeys() {
        ContextKeys decomposed = ContextKeys.of(EN, PathKind.RESOLVED, List.of("Sleep"), "Café  restless");
        ContextKeys precomposed = ContextKeys.of(EN, PathKind.RESOLVED, List.of("Sleep"), "Café restless");
        assertThat(decomposed).isEqualTo(precomposed);
        assertThat(ContextKeys.of(EN, PathKind.FLAT, List.of(), "Morning").get(KeyKind.TEXT))
                .isNotEqualTo(ContextKeys.of(EN, PathKind.FLAT, List.of(), "morning").get(KeyKind.TEXT));
    }

    @Test
    void keysPerPathKind() {
        assertThat(ContextKeys.of(EN, PathKind.RESOLVED, List.of("Sleep", "night"), "restless").keys())
                .containsOnlyKeys(KeyKind.values());
        assertThat(ContextKeys.of(EN, PathKind.FLAT, List.of(), "SLEEP - restless").keys())
                .containsOnlyKeys(KeyKind.EXACT_PATH, KeyKind.TEXT);
        assertThat(ContextKeys.of(EN, PathKind.UNRESOLVED, List.of(), "restless").keys())
                .containsOnlyKeys(KeyKind.TEXT);
    }

    @Test
    void flatRowAndTreeRootShareOnlyText() {
        ContextKeys flat = ContextKeys.of(EN, PathKind.FLAT, List.of(), "Sleep");
        ContextKeys root = ContextKeys.of(EN, PathKind.RESOLVED, List.of(), "Sleep");
        assertThat(flat.get(KeyKind.TEXT)).isEqualTo(root.get(KeyKind.TEXT));
        assertThat(flat.get(KeyKind.EXACT_PATH)).isNotEqualTo(root.get(KeyKind.EXACT_PATH));
    }

    @Test
    void languagesNeverShareKeys() {
        ContextKeys en = ContextKeys.of(EN, PathKind.RESOLVED, List.of("Kopf"), "Schmerz");
        ContextKeys de = ContextKeys.of("de", PathKind.RESOLVED, List.of("Kopf"), "Schmerz");
        for (KeyKind kind : KeyKind.values()) {
            assertThat(en.get(kind)).isNotEqualTo(de.get(kind));
        }
    }

    @Test
    void sameLabelUnderDifferentParentsSharesOnlyText() {
        ContextKeys night = ContextKeys.of(EN, PathKind.RESOLVED, List.of("Sleep", "night"), "restless");
        ContextKeys morning = ContextKeys.of(EN, PathKind.RESOLVED, List.of("Sleep", "morning"), "restless");
        assertThat(night.get(KeyKind.TEXT)).isEqualTo(morning.get(KeyKind.TEXT));
        assertThat(night.get(KeyKind.PARENT)).isNotEqualTo(morning.get(KeyKind.PARENT));
        assertThat(night.get(KeyKind.CHAPTER_PARENT)).isNotEqualTo(morning.get(KeyKind.CHAPTER_PARENT));
    }

    @Test
    void chapterAndParentIgnoresIntermediateAncestors() {
        ContextKeys a = ContextKeys.of(EN, PathKind.RESOLVED, List.of("Sleep", "x", "night"), "restless");
        ContextKeys b = ContextKeys.of(EN, PathKind.RESOLVED, List.of("Sleep", "y", "night"), "restless");
        assertThat(a.get(KeyKind.CHAPTER_PARENT)).isEqualTo(b.get(KeyKind.CHAPTER_PARENT));
        assertThat(a.get(KeyKind.EXACT_PATH)).isNotEqualTo(b.get(KeyKind.EXACT_PATH));
    }
}
