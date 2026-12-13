package com.github.denrzv.repertorytranslator.domain.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.coverage.CoverageCalculator;
import com.github.denrzv.repertorytranslator.domain.coverage.CoverageRow;
import com.github.denrzv.repertorytranslator.domain.coverage.Scope;
import com.github.denrzv.repertorytranslator.domain.coverage.ScopeCoverage;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PathPlannerTest {

    private static final int[] NONE = {};

    private static Comparator<Integer> tieBreak(Tree tree, TypedValue[] ids) {
        int[] depth = tree.depth();
        return Comparator.<Integer>comparingInt(i -> depth[i])
                .thenComparing(i -> ids[i], CodePointOrder.NATIVE_ID)
                .thenComparing(i -> "r" + i, CodePointOrder.TEXT);
    }

    private static Comparator<Integer> byIndex(Tree tree) {
        int[] depth = tree.depth();
        return Comparator.<Integer>comparingInt(i -> depth[i]).thenComparingInt(i -> i);
    }

    private static PathPlanner.Result plan(Tree tree, int[] memory, int[] other, boolean memoryOnly, int batch) {
        boolean[] all = tree.all(true);
        return PathPlanner.plan(tree.graph(), memory, other, memoryOnly, Priority.PATH_COVERAGE, batch,
                byIndex(tree), all, tree.all(false));
    }

    @Test
    void recalculatedAfterARound() {
        Tree tree = new Tree();
        int weather = tree.gap(-1);
        int rain = tree.gap(weather);
        tree.labeled(rain);
        int unrelated = tree.gap(-1);
        List<PathRanker.Ranked> ranked = plan(tree, NONE, new int[] {weather, rain, unrelated}, false, 1).ranked();
        assertThat(ranked.getFirst()).isEqualTo(new PathRanker.Ranked(weather, 1, 1));
        assertThat(ranked).contains(new PathRanker.Ranked(rain, 2, 2));
        assertThat(ranked.getLast()).isEqualTo(new PathRanker.Ranked(unrelated, 3, 1));
    }

    @Test
    void deterministicTiesAndIntegersFirst() {
        Tree tree = new Tree();
        int ten = tree.gap(-1);
        int nine = tree.gap(-1);
        int text = tree.gap(-1);
        int big = tree.gap(-1);
        TypedValue[] ids = {new TypedValue.Int(10), new TypedValue.Int(9), new TypedValue.Text("a1"),
            new TypedValue.Int(500)};
        List<PathRanker.Ranked> ranked = PathRanker.rank(tree.graph(), NONE, new int[] {ten, nine, text, big},
                Priority.PATH_COVERAGE, 100, tieBreak(tree, ids), r -> { });
        assertThat(ranked).extracting(PathRanker.Ranked::row).containsExactly(nine, ten, big, text);
    }

    @Test
    void memoryItemUnblocksAProviderItem() {
        Tree tree = new Tree();
        int parent = tree.gap(-1);
        int child = tree.gap(parent);
        List<PathRanker.Ranked> ranked = plan(tree, new int[] {parent}, new int[] {child}, false, 100).ranked();
        assertThat(ranked).containsExactly(new PathRanker.Ranked(parent, 0, 1), new PathRanker.Ranked(child, 1, 1));
    }

    @Test
    void sourcePriorityKeepsInputOrder() {
        Tree tree = new Tree();
        int a = tree.gap(-1);
        tree.labeled(a);
        int b = tree.gap(-1);
        int c = tree.gap(b);
        List<PathRanker.Ranked> ranked = PathRanker.rank(tree.graph(), NONE, new int[] {c, a, b}, Priority.SOURCE,
                100, byIndex(tree), r -> { });
        assertThat(ranked).extracting(PathRanker.Ranked::row).containsExactly(c, a, b);
        assertThat(ranked).extracting(PathRanker.Ranked::credit).containsExactly(0, 2, 2);
    }

    @Test
    void batchSizeBounds() {
        Tree tree = new Tree();
        int gap = tree.gap(-1);
        for (int bad : new int[] {0, 10_001}) {
            assertThatThrownBy(() -> PathRanker.rank(tree.graph(), NONE, new int[] {gap}, Priority.PATH_COVERAGE,
                    bad, byIndex(tree), r -> { })).hasMessageContaining("between 1 and 10000");
        }
        assertThat(PathRanker.rank(tree.graph(), NONE, new int[] {gap}, Priority.PATH_COVERAGE, 10_000,
                byIndex(tree), r -> { })).hasSize(1);
    }

    @Test
    void twoGapsFilledInOneRound() {
        Tree tree = new Tree();
        int root = tree.labeled(-1);
        int weather = tree.gap(root);
        int rain = tree.gap(weather);
        tree.labeled(rain);
        PathPlanner.Result result = plan(tree, NONE, new int[] {weather, rain}, false, 100);
        assertThat(result.ranked().stream().mapToInt(PathRanker.Ranked::credit).sum()).isEqualTo(1);
        assertThat(result.afterPlan().complete() - result.current().complete()).isEqualTo(3);
        assertThat(result.hypothetical()).isNull();
    }

    @Test
    void unmatchedItemsNotProjectedAsFilled() {
        Tree tree = new Tree();
        int root = tree.labeled(-1);
        int weather = tree.gap(root);
        int rain = tree.gap(weather);
        tree.labeled(rain);
        PathPlanner.Result result = plan(tree, new int[] {weather}, new int[] {rain}, true, 100);
        assertThat(result.current().complete()).isEqualTo(1);
        assertThat(result.afterMemory().complete()).isEqualTo(2);
        assertThat(result.afterPlan()).isEqualTo(result.afterMemory());
        assertThat(result.hypothetical().complete()).isEqualTo(4);
    }

    @Test
    void unscheduledGapAncestorBlocks() {
        Tree tree = new Tree();
        int unselected = tree.gap(-1);
        int x = tree.gap(unselected);
        tree.labeled(x);
        PathPlanner.Result result = plan(tree, NONE, new int[] {x}, false, 1);
        assertThat(result.ranked()).containsExactly(new PathRanker.Ranked(x, 1, 0));
        assertThat(result.afterPlan().complete()).isZero();
    }

    @Test
    void remedyLinkedGain() {
        Tree tree = new Tree();
        int root = tree.labeled(-1);
        int gap = tree.gap(root);
        boolean[] linked = tree.all(false);
        linked[gap] = true;
        PathPlanner.Result result = PathPlanner.plan(tree.graph(), NONE, new int[] {gap}, false,
                Priority.PATH_COVERAGE, 100, byIndex(tree), tree.all(true), linked);
        assertThat(result.current().linkedComplete()).isZero();
        assertThat(result.afterPlan().linkedComplete()).isEqualTo(1);
    }

    @Test
    void rankingKeepsIncrementalStateExact() {
        Random random = new Random(7);
        for (int trial = 0; trial < 150; trial++) {
            Tree tree = randomTree(random);
            int batch = random.nextBoolean() ? 1 : 100;
            PathGraph graph = tree.graph();
            int[] scheduled = scheduled(graph, random);
            PathRanker.rank(graph, NONE, scheduled, Priority.PATH_COVERAGE, batch, byIndex(tree),
                    r -> assertSame(graph, graph.recomputed(tree.depth())));
        }
    }

    @Test
    void prefixGainEqualsARecomputation() {
        Random random = new Random(11);
        for (int trial = 0; trial < 100; trial++) {
            Tree tree = randomTree(random);
            PathGraph graph = tree.graph();
            int[] scheduled = scheduled(graph, random);
            PathPlanner.Result result = PathPlanner.plan(graph, NONE, scheduled, false, Priority.PATH_COVERAGE, 1,
                    byIndex(tree), tree.all(true), tree.all(false));
            for (int k = 0; k < result.afterRound().size(); k++) {
                boolean[] labeled = labeledAfter(tree, result.ranked(), k);
                assertThat(result.afterRound().get(k).complete()).isEqualTo(coverage(tree, labeled));
            }
        }
    }

    @Test
    void projectionAfterFillingEveryGapEqualsFullyLabeledCoverage() {
        Random random = new Random(13);
        for (int trial = 0; trial < 100; trial++) {
            Tree tree = randomTree(random);
            PathGraph graph = tree.graph();
            List<Integer> gaps = new ArrayList<>();
            for (int i = 0; i < graph.size(); i++) {
                if (graph.open(i)) {
                    gaps.add(i);
                }
            }
            PathPlanner.Result result = PathPlanner.plan(graph, NONE,
                    gaps.stream().mapToInt(Integer::intValue).toArray(), false, Priority.PATH_COVERAGE, 100,
                    byIndex(tree), tree.all(true), tree.all(false));
            assertThat(result.afterPlan().complete()).isEqualTo(coverage(tree, tree.all(true)));
        }
    }

    private static boolean[] labeledAfter(Tree tree, List<PathRanker.Ranked> ranked, int round) {
        boolean[] gaps = tree.gaps();
        boolean[] labeled = new boolean[gaps.length];
        for (int i = 0; i < gaps.length; i++) {
            labeled[i] = !gaps[i];
        }
        ranked.stream().filter(r -> r.round() <= round).forEach(r -> labeled[r.row()] = true);
        return labeled;
    }

    /** Complete paths of the whole tree by {@link CoverageCalculator}, for the given labels. */
    private static long coverage(Tree tree, boolean[] labeled) {
        int[] parent = tree.parent();
        int[] depth = tree.depth();
        List<CoverageRow> rows = new ArrayList<>();
        for (int i = 0; i < parent.length; i++) {
            rows.add(new CoverageRow("r" + i, i, Scope.ALL, PathKind.RESOLVED, parent[i] < 0 ? null : "r" + parent[i],
                    depth[i], new CoverageRow.Facts(labeled[i], 1, false, false)));
        }
        List<ScopeCoverage> report = new CoverageCalculator().calculate(rows, Map.of(), false);
        return report.getFirst().paths().complete();
    }

    private static int[] scheduled(PathGraph graph, Random random) {
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < graph.size(); i++) {
            if (graph.open(i) && random.nextInt(5) > 0) {
                rows.add(i);
            }
        }
        return rows.stream().mapToInt(Integer::intValue).toArray();
    }

    private static Tree randomTree(Random random) {
        Tree tree = new Tree();
        int size = 5 + random.nextInt(80);
        int[] depth = new int[size];
        for (int i = 0; i < size; i++) {
            int parent = i == 0 || random.nextInt(6) == 0 ? -1 : (random.nextInt(2) == 0 ? i - 1 : random.nextInt(i));
            if (parent != -1 && depth[parent] >= 12) {
                parent = -1;
            }
            depth[i] = parent == -1 ? 0 : depth[parent] + 1;
            tree.add(parent, random.nextInt(2) == 0, PathKind.RESOLVED);
        }
        return tree;
    }

    private static void assertSame(PathGraph actual, PathGraph expected) {
        for (int i = 0; i < actual.size(); i++) {
            assertThat(actual.missing(i)).isEqualTo(expected.missing(i));
            assertThat(actual.soleMissing(i)).isEqualTo(expected.soleMissing(i));
            assertThat(actual.credit(i)).isEqualTo(expected.credit(i));
        }
    }
}
