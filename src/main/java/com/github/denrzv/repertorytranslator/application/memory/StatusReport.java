package com.github.denrzv.repertorytranslator.application.memory;

import java.util.Map;

/**
 * Memory status at the latest revision: the revision, the total evidence count and counts by origin, source
 * dataset, reuse scope, effective status, automatic flag reason and upstream class, and the latest policy
 * version per dataset.
 */
public record StatusReport(long revision, long evidence, Map<String, Long> byOrigin, Map<String, Long> byDataset,
        Map<String, Long> byScope, Map<String, Long> byStatus, Map<String, Long> byFlag, Map<String, Long> byClass,
        Map<String, Integer> policies) {
}
