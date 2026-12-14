package com.github.denrzv.repertorytranslator.domain.execution;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The immutable execution context built once from the stored plan (run-execution "Immutable execution context
 * built once"). It binds the plan by ID and digest and stores the serialized context together with its digest; the
 * constructor verifies that the digest is the SHA-256 of the stored JSON, so a context cannot exist with a
 * mismatched digest or plan binding. {@code contextJson} may embed transmitted hints and glossary terms, so
 * {@link #toString} never shows it.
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
        String computed = sha256(contextJson);
        if (!computed.equals(contextDigest)) {
            throw new IllegalArgumentException("contextDigest must be the SHA-256 of the context JSON");
        }
    }

    /** The lowercase hex SHA-256 of a UTF-8 context body. */
    public static String sha256(String contextJson) {
        return CanonicalEncoder.hex(CanonicalEncoder.newSha256().digest(contextJson.getBytes(StandardCharsets.UTF_8)));
    }

    @Override
    public String toString() {
        return "ExecutionContext[planId=" + planId + ", contextDigest=" + contextDigest + "]";
    }
}
