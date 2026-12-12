package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.util.List;

/** How one remedy link resolved, its eligibility and the anomalies it raised. */
public record LinkResolution(Status status, RowKey resolvedRowKey, Quarantine quarantine, List<Anomaly> anomalies) {

    /** Resolution of the link's rubric reference. */
    public enum Status {
        RESOLVED,
        AMBIGUOUS,
        MISSING
    }

    public LinkResolution {
        anomalies = List.copyOf(anomalies);
    }
}
