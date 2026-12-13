package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.application.memory.WorkingScope;
import com.github.denrzv.repertorytranslator.domain.planning.PathGraph;
import com.github.denrzv.repertorytranslator.domain.planning.PlanRow;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Every row of one snapshot in compact arrays, for selection, credit and projection (design D2, step 2). */
final class SnapshotModel {

    private final List<PlanRow> rows;

    SnapshotModel(List<PlanRow> rows) {
        this.rows = List.copyOf(rows);
    }

    List<PlanRow> rows() {
        return rows;
    }

    PlanRow row(int i) {
        return rows.get(i);
    }

    int size() {
        return rows.size();
    }

    /** The verbatim ancestor texts of a {@code RESOLVED} row, root first; empty for other rows. */
    List<String> ancestors(int i) {
        if (rows.get(i).kind() != PathKind.RESOLVED) {
            return List.of();
        }
        List<String> texts = new ArrayList<>();
        for (int p = rows.get(i).parent(); p != PathGraph.NONE; p = rows.get(p).parent()) {
            texts.add(rows.get(p).sourceText());
        }
        Collections.reverse(texts);
        return texts;
    }

    /** The depth used for ranking: the path depth of a {@code RESOLVED} row, 0 otherwise. */
    int depth(int i) {
        return rows.get(i).kind() == PathKind.RESOLVED ? rows.get(i).depth() : 0;
    }

    PathGraph graph() {
        int[] parent = new int[rows.size()];
        PathKind[] kinds = new PathKind[rows.size()];
        int[] depth = new int[rows.size()];
        boolean[] gaps = new boolean[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            PlanRow row = rows.get(i);
            parent[i] = row.kind() == PathKind.RESOLVED ? row.parent() : PathGraph.NONE;
            kinds[i] = row.kind();
            depth[i] = depth(i);
            gaps[i] = row.gap();
        }
        return new PathGraph(parent, kinds, depth, gaps);
    }

    boolean[] inScope(boolean allScopes) {
        boolean[] in = new boolean[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            in[i] = WorkingScope.includes(rows.get(i).scope(), allScopes);
        }
        return in;
    }

    boolean[] remedyLinked() {
        boolean[] linked = new boolean[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            linked[i] = rows.get(i).remedyLinked();
        }
        return linked;
    }
}
