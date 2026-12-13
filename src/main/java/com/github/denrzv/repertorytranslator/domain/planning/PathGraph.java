package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.function.IntConsumer;

/**
 * The path graph of one snapshot with exact, never capped, missing counts (design D3). The missing set of a
 * {@code RESOLVED} row is the unfilled gaps among its ancestors and itself; of a {@code FLAT} row, itself if it is
 * an unfilled gap. {@code UNRESOLVED} rows have no complete path and are ignored. A gap's credit is the number of
 * rows whose missing set is that gap alone. Filling a gap updates counts and credits incrementally on the
 * {@code 2 → 1} and {@code 1 → 0} transitions only.
 */
public final class PathGraph {

    public static final int NONE = -1;
    private static final IntConsumer IGNORE = i -> { };

    private final int[] parent;
    private final PathKind[] kinds;
    private final boolean[] originalGaps;
    private final boolean[] open;
    private final int[] missing;
    private final int[] sole;
    private final int[] credit;
    private final int[] childStart;
    private final int[] children;
    private IntConsumer onComplete = IGNORE;
    private IntConsumer onCreditChange = IGNORE;

    /**
     * @param parent the parent row index of each {@code RESOLVED} row, or {@link #NONE}
     * @param kinds the path kind of each row
     * @param depth the depth of each {@code RESOLVED} row (0 at a root); other values are ignored
     * @param gaps whether each row is a gap
     */
    public PathGraph(int[] parent, PathKind[] kinds, int[] depth, boolean[] gaps) {
        int size = parent.length;
        if (kinds.length != size || depth.length != size || gaps.length != size) {
            throw new IllegalArgumentException("row arrays differ in length");
        }
        this.parent = parent.clone();
        this.kinds = kinds.clone();
        this.originalGaps = gaps.clone();
        this.open = gaps.clone();
        this.missing = new int[size];
        this.sole = new int[size];
        this.credit = new int[size];
        this.childStart = new int[size + 1];
        this.children = new int[size];
        indexChildren();
        initialize(depth);
    }

    /** A graph of the same rows with every gap of {@code filled} assumed filled, computed from scratch. */
    public PathGraph recomputed(int[] depth) {
        PathGraph copy = new PathGraph(parent, kinds, depth, originalGaps);
        for (int i = 0; i < open.length; i++) {
            if (originalGaps[i] && !open[i] && kinds[i] != PathKind.UNRESOLVED) {
                copy.open[i] = false;
            }
        }
        copy.initialize(depth);
        return copy;
    }

    public void onComplete(IntConsumer listener) {
        this.onComplete = listener;
    }

    public void onCreditChange(IntConsumer listener) {
        this.onCreditChange = listener;
    }

    public int size() {
        return parent.length;
    }

    public PathKind kind(int row) {
        return kinds[row];
    }

    /** The exact missing count, or -1 for an {@code UNRESOLVED} row. */
    public int missing(int row) {
        return missing[row];
    }

    /** The single missing node when the count is 1, else {@link #NONE}. */
    public int soleMissing(int row) {
        return sole[row];
    }

    public int credit(int row) {
        return credit[row];
    }

    /** Whether the row is a gap that is not assumed filled. */
    public boolean open(int row) {
        return open[row];
    }

    public boolean complete(int row) {
        return missing[row] == 0;
    }

    /**
     * Assumes gap {@code gap} filled and updates every row below it. A labeled row (scheduled in
     * {@code translate-all}) is already filled, so filling it changes nothing.
     */
    public void fill(int gap) {
        if (kinds[gap] == PathKind.UNRESOLVED) {
            throw new IllegalArgumentException("row " + gap + " has no path to fill");
        }
        if (!open[gap]) {
            return;
        }
        open[gap] = false;
        Deque<Integer> stack = new ArrayDeque<>();
        stack.push(gap);
        while (!stack.isEmpty()) {
            int row = stack.pop();
            decrement(row);
            for (int c = childStart[row]; c < childStart[row + 1]; c++) {
                stack.push(children[c]);
            }
        }
    }

    private void decrement(int row) {
        int old = missing[row];
        missing[row] = old - 1;
        if (old == 2) {
            int single = findSole(row);
            sole[row] = single;
            credit[single]++;
            onCreditChange.accept(single);
        } else if (old == 1) {
            int single = sole[row];
            credit[single]--;
            sole[row] = NONE;
            onCreditChange.accept(single);
            onComplete.accept(row);
        }
    }

    private int findSole(int row) {
        int current = row;
        while (current != NONE) {
            if (open[current]) {
                return current;
            }
            current = parent[current];
        }
        throw new IllegalStateException("row " + row + " has no missing node");
    }

    private void indexChildren() {
        for (int i = 0; i < parent.length; i++) {
            if (kinds[i] == PathKind.RESOLVED && parent[i] != NONE) {
                childStart[parent[i] + 1]++;
            }
        }
        for (int i = 0; i < parent.length; i++) {
            childStart[i + 1] += childStart[i];
        }
        int[] next = Arrays.copyOf(childStart, parent.length);
        for (int i = 0; i < parent.length; i++) {
            if (kinds[i] == PathKind.RESOLVED && parent[i] != NONE) {
                children[next[parent[i]]++] = i;
            }
        }
    }

    private void initialize(int[] depth) {
        Arrays.fill(credit, 0);
        Arrays.fill(sole, NONE);
        for (int row : resolvedByDepth(depth)) {
            int above = parent[row] == NONE ? 0 : missing[parent[row]];
            missing[row] = (open[row] ? 1 : 0) + above;
        }
        for (int i = 0; i < parent.length; i++) {
            switch (kinds[i]) {
                case FLAT -> missing[i] = open[i] ? 1 : 0;
                case UNRESOLVED -> missing[i] = -1;
                case RESOLVED -> { }
            }
            if (missing[i] == 1) {
                sole[i] = findSole(i);
                credit[sole[i]]++;
            }
        }
    }

    private int[] resolvedByDepth(int[] depth) {
        int max = 0;
        for (int i = 0; i < parent.length; i++) {
            if (kinds[i] == PathKind.RESOLVED) {
                max = Math.max(max, depth[i]);
            }
        }
        int[] start = new int[max + 2];
        int count = 0;
        for (int i = 0; i < parent.length; i++) {
            if (kinds[i] == PathKind.RESOLVED) {
                start[depth[i] + 1]++;
                count++;
            }
        }
        for (int d = 0; d <= max; d++) {
            start[d + 1] += start[d];
        }
        int[] order = new int[count];
        for (int i = 0; i < parent.length; i++) {
            if (kinds[i] == PathKind.RESOLVED) {
                order[start[depth[i]]++] = i;
            }
        }
        return order;
    }
}
