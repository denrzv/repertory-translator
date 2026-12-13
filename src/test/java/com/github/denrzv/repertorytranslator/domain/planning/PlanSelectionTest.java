package com.github.denrzv.repertorytranslator.domain.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlanSelectionTest {

    private static final String STITCHING = "stitching pain";

    private static PlanSelection selection(List<String> chapters, List<String> terms) {
        return new PlanSelection(false, chapters, List.of(), List.of(), List.of(), List.of(), terms, List.of(),
                List.of());
    }

    private static List<String> keys(List<PlanRow> rows, List<Integer> selected) {
        return selected.stream().map(i -> rows.get(i).rowKey()).toList();
    }

    private static List<PlanRow> painRows() {
        Rows rows = new Rows();
        int two = rows.add(PathGraph.NONE, "Pain", true, "2", Rows.MAIN, new TypedValue.Int(1));
        int three = rows.add(PathGraph.NONE, "Pain", true, "3", Rows.MAIN, new TypedValue.Int(2));
        rows.gap(two, STITCHING, "2");
        rows.gap(three, STITCHING, "3");
        rows.gap(two, "burning pain", "2");
        return rows.list();
    }

    @Test
    void chapterAndTermIntersect() {
        List<PlanRow> rows = painRows();
        List<Integer> selected = selection(List.of("2"), List.of(STITCHING)).resolve(rows).select(i -> null);
        assertThat(keys(rows, selected)).containsExactly("r2");
    }

    @Test
    void repeatedValuesUnite() {
        List<PlanRow> rows = painRows();
        List<Integer> selected = selection(List.of("3", "2", "2"), List.of(STITCHING)).resolve(rows)
                .select(i -> null);
        assertThat(keys(rows, selected)).containsExactly("r2", "r3");
    }

    @Test
    void valuesAreNormalizedForTheDigest() {
        PlanSelection selection = selection(List.of("3", "10", "2", "3"), List.of("Stitching  PAIN", STITCHING));
        assertThat(selection.chapters()).containsExactly("10", "2", "3");
        assertThat(selection.terms()).containsExactly(STITCHING);
        assertThat(selection.definition()).containsKeys("scope", "chapter", "term", "memoryDecision");
    }

    @Test
    void termWithoutWordRejected() {
        assertThatThrownBy(() -> selection(List.of(), List.of(" , "))).isInstanceOf(SelectionRejected.class)
                .hasMessageContaining("has no word");
    }

    @Test
    void chapterOutsideTheWorkingScope() {
        Rows rows = new Rows();
        rows.add(PathGraph.NONE, "Old", false, "43", "CHAPTER:43", new TypedValue.Int(9));
        assertThatThrownBy(() -> selection(List.of("43"), List.of()).resolve(rows.list()))
                .isInstanceOf(SelectionRejected.class).hasMessageContaining("chapter 43")
                .hasMessageContaining("--all-scopes");
        PlanSelection all = new PlanSelection(true, List.of("43"), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of());
        assertThat(all.resolve(rows.list()).select(i -> null)).containsExactly(0);
        assertThat(PlanSelection.none(false).resolve(rows.list()).select(i -> null)).isEmpty();
    }

    @Test
    void unknownSelectorsRejected() {
        List<PlanRow> rows = painRows();
        PlanSelection unknownRow = new PlanSelection(false, List.of(), List.of(), List.of(), List.of("r999999"),
                List.of(), List.of(), List.of(), List.of());
        assertThatThrownBy(() -> unknownRow.resolve(rows)).hasMessageContaining("r999999");
        assertThatThrownBy(() -> selection(List.of("7"), List.of()).resolve(rows)).hasMessageContaining("7");
    }

    @Test
    void subtreeIncludesItsRootOnly() {
        Rows rows = new Rows();
        int sleep = rows.add(PathGraph.NONE, "Sleep", true, "2", Rows.MAIN, new TypedValue.Int(1));
        int restless = rows.add(sleep, "restless", true, "2", Rows.MAIN, new TypedValue.Int(2));
        rows.add(restless, "night", true, "2", Rows.MAIN, new TypedValue.Int(3));
        PlanSelection subtree = new PlanSelection(false, List.of(), List.of("r1"), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of());
        assertThat(subtree.resolve(rows.list()).select(i -> null)).containsExactly(1, 2);
    }

    @Test
    void stateAndMemoryDecisionFilters() {
        List<PlanRow> rows = painRows();
        PlanSelection missing = new PlanSelection(false, List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(PlanSelection.MISSING), List.of("conflict"));
        assertThat(missing.needsDecision()).isTrue();
        List<Integer> selected = missing.resolve(rows)
                .select(i -> i == 3 ? ReuseDecision.CONFLICT : ReuseDecision.HINT);
        assertThat(selected).containsExactly(3);
        assertThatThrownBy(() -> PlanSelection.decision("maybe")).isInstanceOf(SelectionRejected.class);
        assertThat(PlanSelection.optionName(ReuseDecision.NO_MATCH)).isEqualTo("no-match");
    }

    @Test
    void ambiguousNativeIds() {
        Rows rows = new Rows();
        rows.add(PathGraph.NONE, "a", false, "2", Rows.MAIN, new TypedValue.Int(42));
        rows.add(PathGraph.NONE, "b", false, "2", Rows.MAIN, new TypedValue.Int(42));
        rows.add(PathGraph.NONE, "c", false, "2", Rows.MAIN, new TypedValue.Int(7));
        rows.add(PathGraph.NONE, "d", false, "2", Rows.MAIN, new TypedValue.Text("7"));
        PlanSelection byId = new PlanSelection(false, List.of(), List.of(), List.of(), List.of(), List.of("42"),
                List.of(), List.of(), List.of());
        assertThatThrownBy(() -> byId.resolve(rows.list())).hasMessageContaining("native ID 42 is ambiguous")
                .hasMessageContaining("r0, r1");
        PlanSelection seven = new PlanSelection(false, List.of(), List.of(), List.of("7"), List.of(), List.of(),
                List.of(), List.of(), List.of());
        assertThatThrownBy(() -> seven.resolve(rows.list())).hasMessageContaining("ambiguous");
        PlanSelection byKey = new PlanSelection(false, List.of(), List.of(), List.of(), List.of("r1"), List.of(),
                List.of(), List.of(), List.of());
        assertThat(byKey.resolve(rows.list()).select(i -> null)).containsExactly(1);
        assertThat(new NativeIdSelector(rows.list().stream().map(PlanRow::nativeId).toList()).matching("7"))
                .containsExactly(2, 3);
    }
}
