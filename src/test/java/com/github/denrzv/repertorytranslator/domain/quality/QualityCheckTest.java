package com.github.denrzv.repertorytranslator.domain.quality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class QualityCheckTest {

    private static List<QualityFlag> check(String source, List<String> ancestors, String target) {
        return QualityCheck.check(source, ancestors, target);
    }

    private static List<QualityFlag> check(String source, List<String> ancestors, String target, Strategy strategy) {
        return QualityCheck.check(source, ancestors, target, strategy);
    }

    @Test
    void flagsChangedAddedAndDroppedNumbers() {
        assertThat(check("Pain, 3 hours", List.of(), "боль, 5 часов"))
                .containsExactly(QualityFlag.NUMBER);
        assertThat(check("3 and 3 hours", List.of(), "3 и 5 часов"))
                .containsExactly(QualityFlag.NUMBER);
        assertThat(check("3 hours", List.of(), "боль"))
                .containsExactly(QualityFlag.NUMBER);
        assertThat(check("Pain, 3 hours", List.of(), "боль, 3 часа"))
                .isEmpty();
    }

    @Test
    void flagsDroppedNegation() {
        assertThat(check("Thirst, not", List.of(), "жажда"))
                .containsExactly(QualityFlag.NEGATION);
        assertThat(check("Without thirst", List.of(), "жажда"))
                .containsExactly(QualityFlag.NEGATION);
    }

    @Test
    void flagsSwappedSide() {
        assertThat(check("Pain, left side", List.of(), "боль справа"))
                .containsExactly(QualityFlag.SIDE);
    }

    @Test
    void flagsChangedTime() {
        assertThat(check("Cough, morning", List.of(), "кашель вечером"))
                .containsExactly(QualityFlag.TIME);
    }

    @Test
    void flagsSwappedModality() {
        assertThat(check("Pain, worse from motion", List.of(), "боль, лучше от движения"))
                .containsExactly(QualityFlag.MODALITY);
    }

    @Test
    void acceptsRelievedAndIncreasingWithoutModalitySwap() {
        assertThat(check("Pain, relieved by pressure", List.of(), "боль облегчается от давления"))
                .doesNotContain(QualityFlag.MODALITY);
        assertThat(check("Pain, increasing", List.of(), "боль усиливается"))
                .doesNotContain(QualityFlag.MODALITY);
        assertThat(check("Pain, relieved by pressure", List.of(), "боль хуже от давления"))
                .contains(QualityFlag.MODALITY);
    }

    @Test
    void flagsReliefStrength() {
        assertThat(check("Pain, better from pressure", List.of(), "боль проходит от давления"))
                .contains(QualityFlag.RELIEF_STRENGTH);
    }

    @Test
    void flagsReliefStrengthWhenTargetHasMoreDisappearanceCuesThanContext() {
        assertThat(check("Pain better when motion ceases", List.of(),
                "боль облегчается и исчезает при прекращении движения"))
                .contains(QualityFlag.RELIEF_STRENGTH);
    }

    @Test
    void doesNotFlagReliefStrengthForPassageDirections() {
        assertThat(check("Pain extending from left to right", List.of(), "боль проходит слева направо"))
                .doesNotContain(QualityFlag.RELIEF_STRENGTH);
    }

    @Test
    void flagsReliefStrengthForTemporalPassagePhrases() {
        assertThat(check("Pain, better in evening", List.of(), "боль облегчается и проходит по вечерам"))
                .contains(QualityFlag.RELIEF_STRENGTH);
        assertThat(check("Pain, better after 3 hours", List.of(), "боль облегчается и проходит через 3 часа"))
                .contains(QualityFlag.RELIEF_STRENGTH);
    }

    @Test
    void flagsAddedAnatomyAbsentFromContext() {
        assertThat(check("after eating", List.of("Nausea"), "тошнота в животе после еды"))
                .containsExactly(QualityFlag.ADDED_ANATOMY);
    }

    @Test
    void doesNotFlagAnimalWordsAsAbdomenAnatomy() {
        assertThat(check("Fear of animals", List.of("Mind"), "страх животных"))
                .doesNotContain(QualityFlag.ADDED_ANATOMY);
        assertThat(check("Pain", List.of(), "боль в животе"))
                .containsExactly(QualityFlag.ADDED_ANATOMY);
    }

    @Test
    void flagsLatinScriptWords() {
        assertThat(check("Pain in the joints when walking", List.of(), "Pain in the joints when walking"))
                .containsExactly(QualityFlag.SCRIPT);
    }

    @Test
    void acceptsGermanCuesWithoutFalsePositives() {
        assertThat(check("Schmerz, links", List.of(), "боль слева")).isEmpty();
        assertThat(check("Husten, morgens, schlimmer", List.of(), "кашель утром, хуже")).isEmpty();
    }

    @Test
    void acceptsPreservedNegationAbbreviationsAndSingleLatinWord() {
        assertThat(check("Without thirst", List.of(), "без жажды")).isEmpty();
        assertThat(check("Cough", List.of(), "кашель agg. a.m.")).isEmpty();
        assertThat(check("Pain", List.of(), "боль Pain")).isEmpty();
    }

    @Test
    void ignoresSubstringFalseCues() {
        assertThat(check("Pain", List.of(), "правильно")).isEmpty();
        assertThat(check("Pain, right", List.of(), "боль правильно")).containsExactly(QualityFlag.SIDE);
        assertThat(check("Pain, not", List.of(), "неделя")).containsExactly(QualityFlag.NEGATION);
        assertThat(check("Pain", List.of(), "утрата")).isEmpty();
        assertThat(check("Pain", List.of(), "головокружение")).isEmpty();
    }

    @Test
    void acceptsAncestorSupportForAnatomyAndRelief() {
        assertThat(check("Pain, after eating", List.of("Abdomen"), "боль в животе после еды")).isEmpty();
        assertThat(check("Pain", List.of("Pain, disappears"), "проходит")).isEmpty();
    }

    @Test
    void acceptsSideStatedByParentAndRepeatedInTarget() {
        assertThat(check("Pain, after eating", List.of("Pain, left"), "боль слева после еды")).isEmpty();
    }

    @Test
    void reportsMultipleFlagsInEnumOrderWithoutDuplicates() {
        assertThat(check("Pain, left, 3 hours", List.of(), "боль справа, 5 часов"))
                .containsExactly(QualityFlag.NUMBER, QualityFlag.SIDE);
    }

    @Test
    void flagsMergedSegmentsForFlatPathsOnly() {
        assertThat(check("Sleep, deep", List.of(), "Спи крепко", Strategy.FLAT_PATH))
                .containsExactly(QualityFlag.SEGMENTS_MERGED);
        assertThat(check("Sleep, chill (mania-a-potu), during", List.of(),
                "Сон, озноб (mania-a-potu), во время", Strategy.FLAT_PATH))
                .doesNotContain(QualityFlag.SEGMENTS_MERGED);
        assertThat(check("Sleep, dreams, stone lying on him", List.of(),
                "Сон, сны, камень, лежащий на нём", Strategy.FLAT_PATH))
                .doesNotContain(QualityFlag.SEGMENTS_MERGED);
    }

    @Test
    void flagsMergedSegmentsOnSegmentStrategyLabelsButNotOnExplicitTreeLabels() {
        assertThat(QualityCheck.check("menses, during", List.of("Sleep, deep"), "во время менструации",
                Strategy.TREE_LABEL, true)).containsExactly(QualityFlag.SEGMENTS_MERGED);
        assertThat(QualityCheck.check("deep", List.of("Sleep"), "глубокий", Strategy.TREE_LABEL, true)).isEmpty();
        assertThat(QualityCheck.check("menses, during", List.of("Sleep, deep"), "менструация, во время",
                Strategy.TREE_LABEL, true)).isEmpty();
        assertThat(QualityCheck.check("menses, during", List.of("Sleep, deep"), "во время менструации",
                Strategy.TREE_LABEL, false)).isEmpty();
        assertThat(check("menses, during", List.of("Sleep, deep"), "во время менструации",
                Strategy.TREE_LABEL)).isEmpty();
    }

    @Test
    void ignoresCommasInsideParenthesesForMergedSegments() {
        assertThat(check("Sleep, (chill, during)", List.of(), "Сон (озноб, днём)", Strategy.FLAT_PATH))
                .containsExactly(QualityFlag.SEGMENTS_MERGED);
        assertThat(check("Sleep, (chill, during)", List.of(), "Сон, (озноб, днём)", Strategy.FLAT_PATH))
                .isEmpty();
        assertThat(check("Sleep, chill (chill, night)", List.of(),
                "Сон, озноб (озноб, ночь)", Strategy.FLAT_PATH)).isEmpty();
    }

    @Test
    void doesNotFlagMoreTargetSegmentsOrTreeLabels() {
        assertThat(check("Sleep, dreams", List.of(), "Сон, сны, камень", Strategy.FLAT_PATH)).isEmpty();
        assertThat(check("Sleep, dreams, stone lying on him", List.of(), "Сон", Strategy.TREE_LABEL))
                .doesNotContain(QualityFlag.SEGMENTS_MERGED);
        assertThat(check("Sleep, deep", List.of(), "Спи крепко")).isEmpty();
    }

    @Test
    void qualityFlagsAreAlphabeticallyOrdered() {
        assertThat(Arrays.stream(QualityFlag.values()).map(Enum::name).toList()).containsExactly(
                "ADDED_ANATOMY", "INCONSISTENT_HEADING", "MODALITY", "NEGATION", "NUMBER", "PATH_INCOMPLETE",
                "RELIEF_STRENGTH", "SCRIPT", "SEGMENTS_MERGED", "SIDE", "TIME");
    }

    @Test
    void mergedSegmentsKeepEnumOrderWithOtherFlags() {
        assertThat(check("Pain, left side", List.of(), "боль справа", Strategy.FLAT_PATH))
                .containsExactly(QualityFlag.SEGMENTS_MERGED, QualityFlag.SIDE);
    }

    @Test
    void isDeterministicImmutableAndBlankSafe() {
        List<String> ancestors = List.of("Pain, left");
        List<QualityFlag> first = check("Pain, left, 3 hours", ancestors, "боль справа, 5 часов");
        List<QualityFlag> second = check("Pain, left, 3 hours", ancestors, "боль справа, 5 часов");

        assertThat(second).isEqualTo(first);
        assertThat(check("", List.of(), "")).isEmpty();
        assertThat(check("   ", List.of("  "), "\t")).isEmpty();
        assertThat(check(null, null, null)).isEmpty();
        assertThatThrownBy(() -> first.add(QualityFlag.SCRIPT))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
