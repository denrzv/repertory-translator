package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.util.List;
import java.util.Objects;

/**
 * One anomaly. {@code sourcePosition} is the position of the first affected record in its own table (rubrics
 * for row anomalies, remedy links for link anomalies). {@code detail} never contains label text.
 */
public record Anomaly(AnomalyType type, List<RowKey> rowKeys, NativeId nativeId, long sourcePosition,
        String detail) {

    public Anomaly {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(detail, "detail");
        rowKeys = List.copyOf(rowKeys);
    }
}
