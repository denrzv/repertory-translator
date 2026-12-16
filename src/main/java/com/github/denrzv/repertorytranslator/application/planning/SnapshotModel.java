package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.application.memory.WorkingScope;
import com.github.denrzv.repertorytranslator.domain.planning.PathGraph;
import com.github.denrzv.repertorytranslator.domain.planning.PlanRow;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import com.github.denrzv.repertorytranslator.domain.text.TopLevelSegments;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Every row of one snapshot in compact arrays, for selection, credit and projection (design D2, step 2). */
final class SnapshotModel {

    private final List<PlanRow> rows;
    private Map<List<String>, Integer> prefixIndex;

    /** A derived flat-segment parent row index (or {@link PathGraph#NONE}) and the verbatim remainder text. */
    record FlatSegment(int parent, String text) {
    }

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

    /**
     * The derived parent and verbatim remainder text of a flat row: the longest proper top-level prefix that is the
     * path of another row of the snapshot, choosing the lowest source position, or the whole path without parent.
     */
    FlatSegment flatSegment(int i) {
        PlanRow row = rows.get(i);
        List<String> segments = TopLevelSegments.split(row.sourceText());
        Map<List<String>, Integer> index = prefixIndex();
        for (int length = segments.size() - 1; length >= 1; length--) {
            Integer parent = index.get(List.copyOf(segments.subList(0, length)));
            if (parent != null && parent != i) {
                return new FlatSegment(parent, remainder(row.sourceText(), length));
            }
        }
        return new FlatSegment(PathGraph.NONE, row.sourceText());
    }

    private Map<List<String>, Integer> prefixIndex() {
        if (prefixIndex == null) {
            Map<List<String>, Integer> index = new HashMap<>();
            for (int i = 0; i < rows.size(); i++) {
                index.putIfAbsent(TopLevelSegments.split(rows.get(i).sourceText()), i);
            }
            prefixIndex = index;
        }
        return prefixIndex;
    }

    /** The verbatim substring after the {@code segments}-th top-level comma and its following spaces. */
    private static String remainder(String text, int segments) {
        int depth = 0;
        int commas = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            } else if (c == ',' && depth == 0) {
                commas++;
                if (commas == segments) {
                    int start = i + 1;
                    while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
                        start++;
                    }
                    return text.substring(start);
                }
            }
        }
        return text;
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
