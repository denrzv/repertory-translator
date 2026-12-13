package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.estimate.Estimate;
import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.planning.PathPlanner;
import com.github.denrzv.repertorytranslator.domain.planning.PathRanker;
import java.util.List;
import java.util.Map;

/**
 * The result of {@code computePlan}: the resolved inputs, the selection counts, the ranked items, the projection,
 * the estimate, the canonical definition and the digest. Preview renders it; create persists it.
 */
record ComputedPlan(PlanInputs inputs, SnapshotModel model, Selection selection, List<Ranked> items,
        PathPlanner.Result paths, Estimate estimate, DispatchEligibility.Plan dispatch,
        Map<String, List<String>> definition, String digest) {

    /** Selected, preserved and excluded counts; excluded rows by reason, each reason counted once per row. */
    record Selection(long selected, long preserved, long suppliedScheduled, long excluded,
            Map<String, Long> excludedByReason) {

        public Selection {
            excludedByReason = Map.copyOf(excludedByReason);
        }
    }

    /** One item in plan order, with its position (from 1), round and credit. */
    record Ranked(int position, PlannedItem item, PathRanker.Ranked rank) {
    }

    public ComputedPlan {
        items = List.copyOf(items);
        definition = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(definition));
    }

    long itemCount() {
        return items.size();
    }
}
