package com.github.denrzv.repertorytranslator.domain.estimate;

import com.github.denrzv.repertorytranslator.domain.planning.Route;
import java.util.List;
import java.util.Objects;

/**
 * One scheduled item as the estimator sees it, in plan order: its route, unit and effective input, verbatim
 * ancestor context (the request-group key), component code points, the reused form of a {@code MEMORY} item, the
 * rights reason that blocks its remote verification under the estimation hypothesis (or null) and the hint forms
 * excluded by rights.
 */
public record EstimateItem(Route route, String unitId, String effectiveInputId, List<String> context,
        long sourceCodePoints, long contextCodePoints, long glossaryCodePoints, long hintCodePoints,
        String reusedForm, String verificationBlockedReason, int hintsExcluded) {

    public EstimateItem {
        Objects.requireNonNull(route, "route");
        Objects.requireNonNull(unitId, "unitId");
        Objects.requireNonNull(effectiveInputId, "effectiveInputId");
        context = List.copyOf(context);
    }
}
