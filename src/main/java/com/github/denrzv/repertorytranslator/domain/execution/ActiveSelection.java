package com.github.denrzv.repertorytranslator.domain.execution;

import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.time.Instant;
import java.util.Objects;

/**
 * One entry of the append-only active-translation selection history (run-execution "Active candidate without
 * overwriting supplied labels"). {@code candidateId} is null for a revert to no candidate, and is the store's
 * integer candidate ID otherwise. Selecting a candidate never changes the imported supplied label.
 */
public record ActiveSelection(long snapshotId, RowKey rowKey, String targetLanguage, long sequence, Long candidateId,
        long runId, Instant selectedAt) {

    public ActiveSelection {
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(targetLanguage, "targetLanguage");
        Objects.requireNonNull(selectedAt, "selectedAt");
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be at least 1");
        }
    }
}
