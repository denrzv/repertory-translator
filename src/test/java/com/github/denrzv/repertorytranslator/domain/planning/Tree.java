package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A small test tree: rows added in order with a parent index (or -1), a gap flag and an optional kind. */
final class Tree {

    private final List<Integer> parents = new ArrayList<>();
    private final List<Boolean> gaps = new ArrayList<>();
    private final List<PathKind> kinds = new ArrayList<>();

    int labeled(int parent) {
        return add(parent, false, PathKind.RESOLVED);
    }

    int gap(int parent) {
        return add(parent, true, PathKind.RESOLVED);
    }

    int add(int parent, boolean gap, PathKind kind) {
        parents.add(parent);
        gaps.add(gap);
        kinds.add(kind);
        return parents.size() - 1;
    }

    int[] parent() {
        return parents.stream().mapToInt(Integer::intValue).toArray();
    }

    int[] depth() {
        int[] depth = new int[parents.size()];
        for (int i = 0; i < depth.length; i++) {
            int d = 0;
            for (int p = parents.get(i); p != -1; p = parents.get(p)) {
                d++;
            }
            depth[i] = d;
        }
        return depth;
    }

    boolean[] gaps() {
        boolean[] g = new boolean[gaps.size()];
        for (int i = 0; i < g.length; i++) {
            g[i] = gaps.get(i);
        }
        return g;
    }

    PathKind[] kinds() {
        return kinds.toArray(PathKind[]::new);
    }

    PathGraph graph() {
        return new PathGraph(parent(), kinds(), depth(), gaps());
    }

    boolean[] all(boolean value) {
        boolean[] flags = new boolean[parents.size()];
        Arrays.fill(flags, value);
        return flags;
    }
}
