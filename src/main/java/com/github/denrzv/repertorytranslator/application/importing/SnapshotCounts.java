package com.github.denrzv.repertorytranslator.application.importing;

import java.util.Map;
import java.util.TreeMap;

/** Stored counts of one snapshot. Anomaly counts are keyed by type name, in name order. */
public record SnapshotCounts(long rubrics, long chapters, long remedyLinks, long references,
        long otherDatasetRecords, Quarantined quarantined, Map<String, Long> anomaliesByType) {

    /** Quarantined rows and remedy links. */
    public record Quarantined(long rows, long remedyLinks) {
    }

    public SnapshotCounts {
        anomaliesByType = java.util.Collections.unmodifiableMap(new TreeMap<>(anomaliesByType));
    }
}
