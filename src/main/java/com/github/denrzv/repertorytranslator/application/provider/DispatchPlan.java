package com.github.denrzv.repertorytranslator.application.provider;

/**
 * The dispatch-relevant definition of a published plan; {@code profileJson} is null without a pinned profile.
 * {@code profileSha256} is the SHA-256 of the original profile file bytes as pinned by the plan definition;
 * {@code profileJson} is the canonical frozen profile content.
 */
public record DispatchPlan(long planId, String planDigest, String snapshotRef, String datasetId,
        String sourceLanguage, String targetLanguage, boolean memoryOnly, long memoryRevision, int glossaryVersion,
        String profileSha256, String profileJson) {
}
