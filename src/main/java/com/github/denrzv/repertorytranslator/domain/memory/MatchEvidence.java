package com.github.denrzv.repertorytranslator.domain.memory;

import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.util.Objects;

/** One evidence entry as the resolver sees it at a memory revision. */
public record MatchEvidence(String evidenceId, DatasetId dataset, Source source, String targetText,
        String upstreamTag, ReuseScope scope, EvidenceStatus status, ContextKeys keys) {

    /** The source row and language pair of the evidence. */
    public record Source(String snapshotRef, String rowKey, String sourceLanguage, String targetLanguage) {
    }

    public MatchEvidence {
        Objects.requireNonNull(evidenceId, "evidenceId");
        Objects.requireNonNull(dataset, "dataset");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(targetText, "targetText");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(keys, "keys");
    }

    public UpstreamClass upstreamClass() {
        return UpstreamClass.classify(upstreamTag);
    }

    /** The support unit: the exact-path key, or the evidence ID when there is none. */
    public String supportUnit() {
        return keys.get(KeyKind.EXACT_PATH).orElse(evidenceId);
    }
}
