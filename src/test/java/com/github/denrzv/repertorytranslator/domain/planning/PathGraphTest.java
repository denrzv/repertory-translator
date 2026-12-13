package com.github.denrzv.repertorytranslator.domain.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PathGraphTest {

    @Test
    void missingSetThroughTwoGaps() {
        Tree tree = new Tree();
        int day = tree.labeled(-1);
        int weather = tree.gap(day);
        int rain = tree.gap(weather);
        PathGraph graph = tree.graph();
        assertThat(graph.missing(rain)).isEqualTo(2);
        assertThat(graph.missing(weather)).isEqualTo(1);
        assertThat(graph.soleMissing(weather)).isEqualTo(weather);
        assertThat(graph.complete(day)).isTrue();
    }

    @Test
    void missingParentCompletesTwoPaths() {
        Tree tree = new Tree();
        int root = tree.labeled(-1);
        int parent = tree.gap(root);
        tree.labeled(parent);
        assertThat(tree.graph().credit(parent)).isEqualTo(2);
    }

    @Test
    void blockedGapHasNoCredit() {
        Tree tree = new Tree();
        int weather = tree.gap(-1);
        int rain = tree.gap(weather);
        PathGraph graph = tree.graph();
        assertThat(graph.credit(weather)).isEqualTo(1);
        assertThat(graph.credit(rain)).isZero();
    }

    @Test
    void threeGapsOnOnePath() {
        Tree tree = new Tree();
        int root = tree.labeled(-1);
        int a = tree.gap(root);
        int b = tree.gap(a);
        int c = tree.gap(b);
        int d = tree.labeled(c);
        PathGraph graph = tree.graph();
        assertThat(List.of(graph.missing(a), graph.missing(b), graph.missing(c), graph.missing(d)))
                .containsExactly(1, 2, 3, 3);
        assertThat(List.of(graph.credit(a), graph.credit(b), graph.credit(c))).containsExactly(1, 0, 0);

        graph.fill(a);
        assertThat(List.of(graph.missing(b), graph.missing(c), graph.missing(d))).containsExactly(1, 2, 2);
        assertThat(List.of(graph.credit(b), graph.credit(c))).containsExactly(1, 0);
        assertThat(graph.complete(c)).isFalse();
        assertThat(graph.complete(d)).isFalse();

        graph.fill(b);
        assertThat(graph.credit(c)).isEqualTo(2);
        assertThat(graph.soleMissing(d)).isEqualTo(c);
    }

    @Test
    void fourGapsNeverCreditAWrongNode() {
        Tree tree = new Tree();
        int a = tree.gap(-1);
        int b = tree.gap(a);
        int c = tree.gap(b);
        int d = tree.gap(c);
        int leaf = tree.labeled(d);
        PathGraph graph = tree.graph();
        graph.fill(b);
        assertThat(graph.missing(leaf)).isEqualTo(3);
        graph.fill(d);
        assertThat(graph.missing(leaf)).isEqualTo(2);
        assertThat(graph.credit(a)).isEqualTo(2);
        assertThat(graph.credit(c)).isZero();
        graph.fill(a);
        assertThat(graph.credit(c)).isEqualTo(3);
    }

    @Test
    void flatAndUnresolvedRows() {
        Tree tree = new Tree();
        int flatGap = tree.add(-1, true, PathKind.FLAT);
        int flatLabeled = tree.add(-1, false, PathKind.FLAT);
        int unresolved = tree.add(-1, true, PathKind.UNRESOLVED);
        PathGraph graph = tree.graph();
        assertThat(graph.credit(flatGap)).isEqualTo(1);
        assertThat(graph.complete(flatLabeled)).isTrue();
        assertThat(graph.missing(unresolved)).isEqualTo(-1);
        assertThat(graph.complete(unresolved)).isFalse();
        assertThatThrownBy(() -> graph.fill(unresolved)).isInstanceOf(IllegalArgumentException.class);
        graph.fill(flatGap);
        assertThat(graph.complete(flatGap)).isTrue();
        assertThat(graph.credit(flatGap)).isZero();
    }

    @Test
    void incrementalResultsEqualFullRecomputation() {
        Random random = new Random(42);
        for (int trial = 0; trial < 200; trial++) {
            Tree tree = randomTree(random);
            PathGraph graph = tree.graph();
            List<Integer> open = new ArrayList<>();
            for (int i = 0; i < graph.size(); i++) {
                if (graph.open(i) && random.nextInt(4) > 0) {
                    open.add(i);
                }
            }
            java.util.Collections.shuffle(open, random);
            int batch = random.nextBoolean() ? 1 : 100;
            for (int i = 0; i < open.size(); i++) {
                graph.fill(open.get(i));
                if ((i + 1) % batch == 0 || i == open.size() - 1) {
                    assertSameState(graph, graph.recomputed(tree.depth()));
                }
            }
        }
    }

    private static Tree randomTree(Random random) {
        Tree tree = new Tree();
        int size = 5 + random.nextInt(60);
        for (int i = 0; i < size; i++) {
            int parent = i == 0 || random.nextInt(6) == 0 ? -1 : chainParent(random, i);
            if (parent != -1 && depthOf(tree, parent) >= 12) {
                parent = -1;
            }
            tree.add(parent, random.nextInt(3) == 0, PathKind.RESOLVED);
        }
        return tree;
    }

    private static int chainParent(Random random, int i) {
        return random.nextInt(3) == 0 ? i - 1 : random.nextInt(i);
    }

    private static int depthOf(Tree tree, int row) {
        return tree.depth()[row];
    }

    private static void assertSameState(PathGraph actual, PathGraph expected) {
        for (int i = 0; i < actual.size(); i++) {
            assertThat(actual.missing(i)).as("missing of %d", i).isEqualTo(expected.missing(i));
            assertThat(actual.soleMissing(i)).as("sole of %d", i).isEqualTo(expected.soleMissing(i));
            assertThat(actual.credit(i)).as("credit of %d", i).isEqualTo(expected.credit(i));
        }
    }
}
