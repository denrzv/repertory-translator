package com.github.denrzv.repertorytranslator.domain.execution;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * An immutable translation result with its complete provenance (run-execution "Candidate persistence and
 * provenance"). Candidates are never edited or deleted; the candidate ID is assigned by the store. The target text
 * is the translation, so {@link #toString} never shows it.
 */
public record TranslationCandidate(long planId, String planDigest, long runId, int workItemPosition,
        int attemptSequence, String requestId, ProviderName provider, String contractVersion,
        String settingsFingerprint, String modelType, String effectiveInputId, String unitId, long snapshotId,
        RowKey rowKey, String targetText, CandidateQuality quality, Instant createdAt, List<String> evidenceIds) {

    public TranslationCandidate {
        Objects.requireNonNull(planDigest, "planDigest");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(contractVersion, "contractVersion");
        Objects.requireNonNull(settingsFingerprint, "settingsFingerprint");
        Objects.requireNonNull(modelType, "modelType");
        Objects.requireNonNull(effectiveInputId, "effectiveInputId");
        Objects.requireNonNull(unitId, "unitId");
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(targetText, "targetText");
        Objects.requireNonNull(quality, "quality");
        Objects.requireNonNull(createdAt, "createdAt");
        evidenceIds = List.copyOf(evidenceIds);
    }

    @Override
    public String toString() {
        return "TranslationCandidate[runId=" + runId + ", requestId=" + requestId + ", quality=" + quality
                + ", target=<redacted>]";
    }
}
