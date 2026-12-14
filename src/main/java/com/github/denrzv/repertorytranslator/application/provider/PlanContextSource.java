package com.github.denrzv.repertorytranslator.application.provider;

import java.util.Collection;
import java.util.Optional;

/** Loads a stored plan's dispatch context as it is now, or empty when no published plan has that ID. */
@FunctionalInterface
public interface PlanContextSource {

    Optional<PlanDispatchContext> load(long planId);

    /**
     * Loads the current context evaluating hint evidence only for the plan positions of one request, so a stale
     * hint in another request is never re-evaluated (execute-translation-runs, "Targeted current authorization").
     */
    default Optional<PlanDispatchContext> load(long planId, Collection<Integer> positions) {
        return load(planId);
    }
}
