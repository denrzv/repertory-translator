package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.source.Rights;

/** The plan row written at staging: the pinned definition and the canonical report. */
public record PlanRecord(String planDigest, String snapshotRef, String datasetId, Rights rights, String mode,
        boolean memoryOnly, String priority, int rankBatchSize, String sourceLanguage, String targetLanguage,
        long memoryRevision, int glossaryVersion, String definitionJson, String profileSha256, String profileJson,
        String reportJson, long itemCount, boolean dispatchable, String dispatchBlockReason) {
}
