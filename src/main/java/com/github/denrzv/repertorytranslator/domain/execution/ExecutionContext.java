package com.github.denrzv.repertorytranslator.domain.execution;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The immutable execution context built once from the stored plan (run-execution "Immutable execution context
 * built once"). It binds the plan by ID and digest and stores the serialized context together with its digest, so
 * resume can verify both. {@code contextJson} may embed transmitted hints and glossary terms, so {@link #toString}
 * never shows it.
 */
public record ExecutionContext(long planId, String planDigest, String contextJson, String contextDigest) {

    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    public ExecutionContext {
        Objects.requireNonNull(planDigest, "planDigest");
        Objects.requireNonNull(contextJson, "contextJson");
        Objects.requireNonNull(contextDigest, "contextDigest");
        if (!DIGEST.matcher(planDigest).matches()) {
            throw new IllegalArgumentException("planDigest must be 64 hex digits");
        }
        if (!DIGEST.matcher(contextDigest).matches()) {
            throw new IllegalArgumentException("contextDigest must be 64 hex digits");
        }
    }

    @Override
    public String toString() {
        return "ExecutionContext[planId=" + planId + ", contextDigest=" + contextDigest + "]";
    }
}
