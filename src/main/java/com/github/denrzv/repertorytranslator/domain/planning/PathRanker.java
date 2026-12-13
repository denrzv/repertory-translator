package com.github.denrzv.repertorytranslator.domain.planning;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.IntConsumer;

/**
 * Orders scheduled items (design D3). {@code MEMORY} items come first, in the given (source) order, as round 0,
 * and are assumed filled before round 1. With path-coverage priority every later round takes the top
 * {@code batchSize} remaining items by descending credit and then the tie-break order, records each item's credit,
 * and fills them, which updates every credit. With source priority the other items keep the given order in one
 * round, each filled in turn so its credit is defined. A credit change pushes a fresh queue entry; stale entries
 * are skipped when polled.
 */
public final class PathRanker {

    public static final int MIN_BATCH = 1;
    public static final int MAX_BATCH = 10_000;

    /** One ranked item: its row, round and credit at the time it was ranked. */
    public record Ranked(int row, int round, int credit) {
    }

    private record Entry(int row, int credit) {
    }

    private PathRanker() {
    }

    /**
     * @param memoryRows the {@code MEMORY} rows in source order
     * @param otherRows the {@code PROVIDER} or {@code UNMATCHED} rows in source order
     * @param tieBreak ascending depth, native ID and row key
     * @param afterRound called with each round number once its items are filled, round 0 included
     */
    public static List<Ranked> rank(PathGraph graph, int[] memoryRows, int[] otherRows, Priority priority,
            int batchSize, Comparator<Integer> tieBreak, IntConsumer afterRound) {
        if (batchSize < MIN_BATCH || batchSize > MAX_BATCH) {
            throw new IllegalArgumentException("the rank batch size must be between 1 and 10000");
        }
        List<Ranked> ranked = new ArrayList<>(memoryRows.length + otherRows.length);
        fillRound(graph, memoryRows, 0, ranked);
        afterRound.accept(0);
        if (priority == Priority.SOURCE) {
            for (int row : otherRows) {
                ranked.add(new Ranked(row, 1, graph.credit(row)));
                graph.fill(row);
            }
            if (otherRows.length > 0) {
                afterRound.accept(1);
            }
            return ranked;
        }
        rankRounds(graph, otherRows, batchSize, tieBreak, afterRound, ranked);
        return ranked;
    }

    private static void rankRounds(PathGraph graph, int[] rows, int batchSize, Comparator<Integer> tieBreak,
            IntConsumer afterRound, List<Ranked> ranked) {
        boolean[] pending = new boolean[graph.size()];
        Comparator<Entry> order = Comparator.comparingInt(Entry::credit).reversed()
                .thenComparing(Entry::row, tieBreak);
        PriorityQueue<Entry> queue = new PriorityQueue<>(Math.max(1, rows.length), order);
        for (int row : rows) {
            pending[row] = true;
            queue.add(new Entry(row, graph.credit(row)));
        }
        graph.onCreditChange(row -> {
            if (pending[row]) {
                queue.add(new Entry(row, graph.credit(row)));
            }
        });
        int remaining = rows.length;
        int round = 1;
        while (remaining > 0) {
            int[] selected = select(graph, queue, pending, Math.min(batchSize, remaining));
            remaining -= selected.length;
            fillRound(graph, selected, round, ranked);
            afterRound.accept(round);
            round++;
        }
        graph.onCreditChange(i -> { });
    }

    private static int[] select(PathGraph graph, PriorityQueue<Entry> queue, boolean[] pending, int count) {
        int[] selected = new int[count];
        int taken = 0;
        while (taken < count) {
            Entry entry = queue.poll();
            if (entry == null) {
                throw new IllegalStateException("the ranking queue ran empty");
            }
            if (pending[entry.row()] && entry.credit() == graph.credit(entry.row())) {
                pending[entry.row()] = false;
                selected[taken++] = entry.row();
            }
        }
        return selected;
    }

    private static void fillRound(PathGraph graph, int[] rows, int round, List<Ranked> ranked) {
        for (int row : rows) {
            ranked.add(new Ranked(row, round, graph.credit(row)));
        }
        for (int row : rows) {
            graph.fill(row);
        }
    }
}
