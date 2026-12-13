package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.List;

/** Builds {@link PlanRow} lists for selection tests; row keys are {@code r<index>}. */
final class Rows {

    static final String MAIN = "MAIN";
    private final List<PlanRow> rows = new ArrayList<>();

    int add(int parent, String text, boolean labeled, String chapter, String scope, TypedValue id) {
        int depth = parent == PathGraph.NONE ? 0 : rows.get(parent).depth() + 1;
        rows.add(new PlanRow("r" + rows.size(), id, chapter, scope, PathKind.RESOLVED, parent, depth, labeled,
                List.of(), false, text));
        return rows.size() - 1;
    }

    int gap(int parent, String text, String chapter) {
        return add(parent, text, false, chapter, MAIN, new TypedValue.Int(rows.size() + 100L));
    }

    List<PlanRow> list() {
        return List.copyOf(rows);
    }
}
