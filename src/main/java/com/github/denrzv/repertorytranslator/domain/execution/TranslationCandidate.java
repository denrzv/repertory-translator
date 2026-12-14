package com.github.denrzv.repertorytranslator.domain.execution;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * An immutable translation result with its complete provenance (run-execution "Candidate persistence and
 * provenance"). A {@code PROVIDER} or {@code MOCK} candidate carries provider, model, request and attempt
 * provenance; a {@code MEMORY} candidate carries its supporting evidence IDs and no fabricated external provider,
 * model, request or attempt identifiers. Candidates are never edited or deleted; the candidate ID is assigned by
 * the store. The target text is the translation, so {@link #toString} never shows it.
 */
public record TranslationCandidate(long planId, String planDigest, long runId, int workItemPosition,
        CandidateOrigin origin, Integer attemptSequence, String requestId, ProviderName provider,
        String contractVersion, String settingsFingerprint, String modelType, String effectiveInputId, String unitId,
        long snapshotId, RowKey rowKey, String targetText, CandidateQuality quality, Instant createdAt,
        List<String> evidenceIds) {

    public TranslationCandidate {
        Objects.requireNonNull(planDigest, "planDigest");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(effectiveInputId, "effectiveInputId");
        Objects.requireNonNull(unitId, "unitId");
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(targetText, "targetText");
        Objects.requireNonNull(quality, "quality");
        Objects.requireNonNull(createdAt, "createdAt");
        evidenceIds = List.copyOf(evidenceIds);
        if (origin == CandidateOrigin.MEMORY) {
            requireNull(attemptSequence, "attemptSequence");
            requireNull(requestId, "requestId");
            requireNull(provider, "provider");
            requireNull(contractVersion, "contractVersion");
            requireNull(settingsFingerprint, "settingsFingerprint");
            requireNull(modelType, "modelType");
            if (evidenceIds.isEmpty()) {
                throw new IllegalArgumentException("a MEMORY candidate must carry its supporting evidence IDs");
            }
            if (quality != CandidateQuality.IMPORTED_UNVERIFIED) {
                throw new IllegalArgumentException("a MEMORY candidate preserves the original evidence quality");
            }
        } else {
            Objects.requireNonNull(attemptSequence, "attemptSequence");
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(contractVersion, "contractVersion");
            Objects.requireNonNull(settingsFingerprint, "settingsFingerprint");
            Objects.requireNonNull(modelType, "modelType");
            if (!evidenceIds.isEmpty()) {
                throw new IllegalArgumentException("an external candidate must not carry memory evidence IDs");
            }
            if (quality == CandidateQuality.IMPORTED_UNVERIFIED) {
                throw new IllegalArgumentException("an external candidate cannot be imported evidence");
            }
            if (origin == CandidateOrigin.MOCK && provider != ProviderName.MOCK) {
                throw new IllegalArgumentException("a MOCK candidate must use the mock provider");
            }
            if (origin == CandidateOrigin.PROVIDER && provider == ProviderName.MOCK) {
                throw new IllegalArgumentException("a PROVIDER candidate cannot use the mock provider");
            }
        }
    }

    private static void requireNull(Object value, String name) {
        if (value != null) {
            throw new IllegalArgumentException("a MEMORY candidate must not set " + name);
        }
    }

    @Override
    public String toString() {
        return "TranslationCandidate[runId=" + runId + ", origin=" + origin + ", quality=" + quality
                + ", target=<redacted>]";
    }
}
