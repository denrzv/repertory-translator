package com.github.denrzv.repertorytranslator.domain.execution;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.util.Objects;

/**
 * One resumable execution of one immutable plan (run-execution "Run targets one immutable plan"). The run ID is
 * assigned by the store at stage time. {@code settingsJson} is the complete effective provider settings without
 * credentials, so resume can re-derive and verify the fingerprint. {@code profileDigest} is null when the run needs
 * no pricing profile (a mock run or a memory-only plan).
 */
public record Run(long planId, String planDigest, ProviderName provider, String settingsJson,
        String settingsFingerprint, String contractVersion, int concurrency, int maxAttempts,
        String retryPolicyIdentity, long memoryRevision, long glossaryVersion, String profileDigest,
        RunState state) {

    public Run {
        Objects.requireNonNull(planDigest, "planDigest");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(settingsJson, "settingsJson");
        Objects.requireNonNull(settingsFingerprint, "settingsFingerprint");
        Objects.requireNonNull(contractVersion, "contractVersion");
        Objects.requireNonNull(retryPolicyIdentity, "retryPolicyIdentity");
        Objects.requireNonNull(state, "state");
        if (concurrency < 1 || concurrency > 16) {
            throw new IllegalArgumentException("concurrency must be between 1 and 16");
        }
        if (maxAttempts < 1 || maxAttempts > 10) {
            throw new IllegalArgumentException("maxAttempts must be between 1 and 10");
        }
        if (memoryRevision < 0) {
            throw new IllegalArgumentException("memoryRevision must not be negative");
        }
        if (glossaryVersion < 0) {
            throw new IllegalArgumentException("glossaryVersion must not be negative");
        }
    }
}
