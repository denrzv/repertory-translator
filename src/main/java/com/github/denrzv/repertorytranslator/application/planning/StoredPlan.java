package com.github.denrzv.repertorytranslator.application.planning;

/** A published plan as stored, with its canonical report. */
public record StoredPlan(long planId, String planDigest, String datasetId, String snapshotRef, String mode,
        boolean memoryOnly, String sourceLanguage, String targetLanguage, long memoryRevision, int glossaryVersion,
        long itemCount, String reportFormat, String reportJson, String createdAt) {
}
