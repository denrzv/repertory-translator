package com.github.denrzv.repertorytranslator.application.provider;

/** The dispatch-relevant definition of a published plan; {@code profileJson} is null without a pinned profile. */
public record DispatchPlan(long planId, String planDigest, String snapshotRef, String datasetId,
        String sourceLanguage, String targetLanguage, boolean memoryOnly, long memoryRevision, int glossaryVersion,
        String profileJson) {
}
