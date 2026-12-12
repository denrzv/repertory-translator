package com.github.denrzv.repertorytranslator.domain.coverage;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CoverageCalculatorTest {

    private static final String DAY = "Day";
    private static final String WEATHER = "Weather";
    private static final String RAIN = "Rain";

    private final CoverageCalculator calculator = new CoverageCalculator();

    private static CoverageRow resolved(String key, long position, String parent, int depth, boolean labeled) {
        return new CoverageRow(key, position, Scope.ALL, PathKind.RESOLVED, parent, depth,
                new CoverageRow.Facts(labeled, Text.codePoints(key), false, false));
    }

    private ScopeCoverage single(List<CoverageRow> rows) {
        List<ScopeCoverage> report = calculator.calculate(rows, Map.of(), false);
        assertThat(report).hasSize(1);
        assertThat(report.getFirst().scope().key()).isEqualTo(Scope.ALL);
        return report.getFirst();
    }

    @Test
    void labelsGapsAndGapCodePoints() {
        ScopeCoverage scope = single(List.of(
                resolved(DAY, 1, null, 0, true), resolved(WEATHER, 2, null, 0, false), resolved(RAIN, 3, null, 0, true)));

        assertThat(scope.labels()).isEqualTo(new ScopeCoverage.Labels(3, 2, 1, 7));
    }

    @Test
    void supplementaryCodePointsCountedOnce() {
        ScopeCoverage scope = single(List.of(resolved("A𝔄", 1, null, 0, false)));

        assertThat(scope.labels().gapCodePoints()).isEqualTo(2);
    }

    @Test
    void missingParentLabelBlocksChildPath() {
        ScopeCoverage scope = single(List.of(resolved(DAY, 1, null, 0, true), resolved(WEATHER, 2, null, 0, false),
                resolved(RAIN, 3, WEATHER, 1, true)));

        assertThat(scope.labels().supplied()).isEqualTo(2);
        assertThat(scope.paths().complete()).isEqualTo(1);
    }

    @Test
    void unresolvedPathsCountedApart() {
        CoverageRow unresolved = new CoverageRow("u", 1, Scope.ALL, PathKind.UNRESOLVED, null, null,
                new CoverageRow.Facts(true, 1, true, false));

        ScopeCoverage scope = single(List.of(unresolved));

        assertThat(scope.labels().supplied()).isEqualTo(1);
        assertThat(scope.paths()).isEqualTo(new ScopeCoverage.Paths(0, 1));
    }

    @Test
    void labeledFlatPathsAreComplete() {
        ScopeCoverage scope = single(List.of(
                new CoverageRow("d", 1, Scope.ALL, PathKind.FLAT, null, null, new CoverageRow.Facts(true, 25, false, false)),
                new CoverageRow("e", 2, Scope.ALL, PathKind.FLAT, null, null, new CoverageRow.Facts(false, 3, false, false))));

        assertThat(scope.labels().supplied()).isEqualTo(1);
        assertThat(scope.paths()).isEqualTo(new ScopeCoverage.Paths(1, 0));
    }

    @Test
    void childrenBeforeParentsEqualRootFirst() {
        List<CoverageRow> childFirst = List.of(resolved(RAIN, 1, WEATHER, 2, true),
                resolved(WEATHER, 2, DAY, 1, true), resolved(DAY, 3, null, 0, true));
        List<CoverageRow> rootFirst = List.of(resolved(DAY, 1, null, 0, true),
                resolved(WEATHER, 2, DAY, 1, true), resolved(RAIN, 3, WEATHER, 2, true));

        assertThat(single(childFirst).paths().complete()).isEqualTo(3);
        assertThat(single(childFirst)).isEqualTo(single(rootFirst));
    }

    @Test
    void unlabeledParentAfterItsChild() {
        ScopeCoverage scope = single(List.of(resolved(RAIN, 1, WEATHER, 2, true),
                resolved(WEATHER, 2, DAY, 1, false), resolved(DAY, 3, null, 0, true)));

        assertThat(scope.paths().complete()).isEqualTo(1);
    }

    @Test
    void quarantineDoesNotChangeOtherCounts() {
        CoverageRow root = resolved("root", 1, null, 0, true);
        CoverageRow child = new CoverageRow("child", 2, Scope.ALL, PathKind.RESOLVED, "root", 1,
                new CoverageRow.Facts(true, 5, true, false));

        ScopeCoverage scope = single(List.of(root, child));

        assertThat(scope.labels().supplied()).isEqualTo(2);
        assertThat(scope.paths().complete()).isEqualTo(2);
        assertThat(scope.quarantinedRows()).isEqualTo(1);
    }

    @Test
    void remedyLinkedCountsAndNotApplicable() {
        CoverageRow complete = new CoverageRow("a", 1, Scope.MAIN, PathKind.RESOLVED, null, 0,
                new CoverageRow.Facts(true, 1, false, true));
        CoverageRow gap = new CoverageRow("b", 2, Scope.MAIN, PathKind.RESOLVED, null, 0,
                new CoverageRow.Facts(false, 1, false, true));
        CoverageRow onlyQuarantinedLink = new CoverageRow("c", 3, Scope.MAIN, PathKind.RESOLVED, null, 0,
                new CoverageRow.Facts(true, 1, false, false));

        List<ScopeCoverage> report = calculator.calculate(List.of(complete, gap, onlyQuarantinedLink), Map.of(), true);

        assertThat(report.getFirst().remedyLinked()).isEqualTo(new ScopeCoverage.RemedyLinked(2, 1));
        assertThat(calculator.calculate(List.of(complete), Map.of(), false).getFirst().remedyLinked()).isNull();
    }

    @Test
    void scopesOrderedMainThenChaptersThenTotal() {
        List<CoverageRow> rows = new ArrayList<>();
        rows.add(row("x43", 1, Scope.chapterKey("43")));
        rows.add(row("m2", 2, Scope.MAIN));
        rows.add(row("x1", 3, Scope.chapterKey("1")));
        rows.add(row("m3", 4, Scope.MAIN));

        List<ScopeCoverage> report = calculator.calculate(rows, Map.of("1", "Personal", "43", "Old Symptoms"), true);

        assertThat(report).extracting(s -> s.scope().key())
                .containsExactly(Scope.MAIN, "CHAPTER:1", "CHAPTER:43", Scope.TOTAL);
        assertThat(report.get(1).scope().displayName()).isEqualTo("Personal");
        assertThat(report.get(2).scope().displayName()).isEqualTo("Old Symptoms");
        assertThat(report.getFirst().labels().rows()).isEqualTo(2);
        assertThat(report.getLast().labels().rows()).isEqualTo(4);
    }

    @Test
    void numericChapterIdsBeforeNonNumeric() {
        assertThat(CoverageCalculator.orderedKeys(java.util.Set.of("CHAPTER:b", "CHAPTER:10", "CHAPTER:9", "CHAPTER:a")))
                .containsExactly("CHAPTER:9", "CHAPTER:10", "CHAPTER:a", "CHAPTER:b");
    }

    @Test
    void synthesisScopeKeys() {
        assertThat(Scope.synthesisKey(2)).isEqualTo(Scope.MAIN);
        assertThat(Scope.synthesisKey(42)).isEqualTo(Scope.MAIN);
        assertThat(Scope.synthesisKey(1)).isEqualTo("CHAPTER:1");
        assertThat(Scope.synthesisKey(43)).isEqualTo("CHAPTER:43");
    }

    private static CoverageRow row(String key, long position, String scope) {
        return new CoverageRow(key, position, scope, PathKind.RESOLVED, null, 0,
                new CoverageRow.Facts(position % 2 == 0, 3, false, false));
    }

    @Test
    void shuffledInputGivesIdenticalReport() {
        List<CoverageRow> rows = new ArrayList<>();
        rows.add(resolved(DAY, 1, null, 0, true));
        rows.add(resolved(WEATHER, 2, DAY, 1, false));
        rows.add(resolved(RAIN, 3, WEATHER, 2, true));
        rows.add(resolved("Wind", 4, DAY, 1, true));
        rows.add(resolved("Gust", 5, "Wind", 2, true));
        List<ScopeCoverage> expected = calculator.calculate(rows, Map.of(), false);
        Random random = new Random(7);
        for (int i = 0; i < 20; i++) {
            Collections.shuffle(rows, random);
            assertThat(calculator.calculate(rows, Map.of(), false)).isEqualTo(expected);
        }
        assertThat(expected.getFirst().paths().complete()).isEqualTo(3);
    }
}
