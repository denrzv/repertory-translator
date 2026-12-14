package com.github.denrzv.repertorytranslator.application.provider;

import java.util.Optional;

/** Loads a stored plan's dispatch context as it is now, or empty when no published plan has that ID. */
@FunctionalInterface
public interface PlanContextSource {

    Optional<PlanDispatchContext> load(long planId);
}
