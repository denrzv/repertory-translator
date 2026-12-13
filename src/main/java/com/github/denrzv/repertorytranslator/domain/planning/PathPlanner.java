package com.github.denrzv.repertorytranslator.domain.planning;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Ranks the scheduled items over a path graph and records the projection stages (design D3): {@code CURRENT}
 * before anything is filled, {@code AFTER_MEMORY} after round 0, {@code AFTER_PLAN} after the {@code PROVIDER}
 * rounds, and the cumulative complete paths after every round. In a memory-only plan the {@code UNMATCHED} items
 * are ranked as if filled, for ordering only: {@code AFTER_PLAN} stays {@code AFTER_MEMORY}, and the figure after
 * the last round is reported separately as {@code HYPOTHETICAL_UNMATCHED_FILLED}.
 */
public final class PathPlanner {

    public static final String CURRENT = "CURRENT";
    public static final String AFTER_MEMORY = "AFTER_MEMORY";
    public static final String AFTER_PLAN = "AFTER_PLAN";
    public static final String HYPOTHETICAL_UNMATCHED_FILLED = "HYPOTHETICAL_UNMATCHED_FILLED";
    public static final String OBSERVED = "OBSERVED";
    public static final String ASSUMES_MEMORY_APPLIED = "ASSUMES_MEMORY_APPLIED";
    public static final String ASSUMES_PLAN = "ASSUMES_MEMORY_APPLIED_AND_PROVIDER_ITEMS_FILLED";
    public static final String NOT_A_QUALITY_CLAIM = "NOT_A_QUALITY_CLAIM";

    /** The ranking and its projection. {@code hypothetical} is null unless the plan is memory-only. */
    public record Result(List<PathRanker.Ranked> ranked, PathProjection.Stage current,
            PathProjection.Stage afterMemory, PathProjection.Stage afterPlan, PathProjection.Stage hypothetical,
            List<PathProjection.Stage> afterRound) {

        public Result {
            ranked = List.copyOf(ranked);
            afterRound = List.copyOf(afterRound);
        }
    }

    private PathPlanner() {
    }

    /**
     * @param inScope the reporting scope per row
     * @param remedyLinked whether each row has a resolved, eligible remedy link
     */
    public static Result plan(PathGraph graph, int[] memoryRows, int[] otherRows, boolean memoryOnly,
            Priority priority, int batchSize, Comparator<Integer> tieBreak, boolean[] inScope,
            boolean[] remedyLinked) {
        PathProjection projection = new PathProjection(graph, inScope, remedyLinked);
        PathProjection.Stage current = projection.stage();
        List<PathProjection.Stage> rounds = new ArrayList<>();
        List<PathRanker.Ranked> ranked = PathRanker.rank(graph, memoryRows, otherRows, priority, batchSize,
                tieBreak, round -> rounds.add(projection.stage()));
        PathProjection.Stage afterMemory = rounds.getFirst();
        PathProjection.Stage last = rounds.getLast();
        return new Result(ranked, current, afterMemory, memoryOnly ? afterMemory : last, memoryOnly ? last : null,
                rounds);
    }
}
