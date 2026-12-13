package com.github.denrzv.repertorytranslator.domain.estimate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Translation request groups (design D6): the distinct effective inputs grouped by verbatim ancestor context in
 * plan order, each group split by {@code maxItemsPerRequest} and {@code maxCodePointsPerRequest}. A request's code
 * points are its context once plus the source, glossary and hints of each item. An item that exceeds the code
 * point limit on its own forms its own request and is counted as oversized.
 */
record RequestGrouper(long groups, Quantity requests, Quantity oversized, Quantity contextPerRequest) {

    static RequestGrouper of(List<EstimateItem> inputs, EstimateProfile profile) {
        Map<List<String>, List<EstimateItem>> groups = new LinkedHashMap<>();
        inputs.forEach(i -> groups.computeIfAbsent(i.context(), k -> new ArrayList<>()).add(i));
        if (inputs.isEmpty()) {
            // No provider work: zero requests are known without any batching limit (memory-only plans).
            Quantity none = Quantity.of(0);
            return new RequestGrouper(0, none, none, none);
        }
        List<String> missing = Estimator.missingBatching(profile);
        if (!missing.isEmpty()) {
            Quantity unknown = new Quantity(null, missing);
            return new RequestGrouper(groups.size(), unknown, unknown, unknown);
        }
        long maxItems = profile.batching().maxItemsPerRequest();
        long maxCodePoints = profile.batching().maxCodePointsPerRequest();
        long requests = 0;
        long oversized = 0;
        long context = 0;
        for (List<EstimateItem> group : groups.values()) {
            long[] split = split(group, maxItems, maxCodePoints);
            requests = Math.addExact(requests, split[0]);
            oversized += split[1];
            context = Math.addExact(context, Math.multiplyExact(split[0], group.getFirst().contextCodePoints()));
        }
        return new RequestGrouper(groups.size(), Quantity.of(requests), Quantity.of(oversized), Quantity.of(context));
    }

    /** Returns {requests, oversized} for one group. */
    private static long[] split(List<EstimateItem> group, long maxItems, long maxCodePoints) {
        long context = group.getFirst().contextCodePoints();
        long requests = 0;
        long oversized = 0;
        long items = 0;
        long codePoints = 0;
        for (EstimateItem item : group) {
            long size = Math.addExact(Math.addExact(item.sourceCodePoints(), item.glossaryCodePoints()),
                    item.hintCodePoints());
            if (Math.addExact(context, size) > maxCodePoints) {
                requests += items > 0 ? 2 : 1;
                oversized++;
                items = 0;
                codePoints = 0;
                continue;
            }
            if (items > 0 && (items + 1 > maxItems || Math.addExact(Math.addExact(context, codePoints), size) > maxCodePoints)) {
                requests++;
                items = 0;
                codePoints = 0;
            }
            items++;
            codePoints = Math.addExact(codePoints, size);
        }
        return new long[] {requests + (items > 0 ? 1 : 0), oversized};
    }

    Estimate.Requests report() {
        List<String> reasons = requests.reasons();
        return new Estimate.Requests(groups, requests.value(), oversized.value(), reasons);
    }
}
