package com.github.denrzv.repertorytranslator.domain.provider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * A single-use authorization for exactly one external operation, issued only by the dispatch gate for a payload the
 * gate prepared itself from the stored plan. It binds the plan ID and digest, the snapshot, the operation, the
 * provider, the destination, the settings fingerprint, the request ID, the exact payload digest, the reservation
 * and its consumed amount, and the expiry. The reservation fields are null for unpriced glossary operations.
 */
public record DispatchPermit(String permitId, long planId, String planDigest, String snapshotRef,
        Operation operation, ProviderName provider, Destination destination, String settingsFingerprint,
        String requestId, String payloadDigest, String reservationId, BigDecimal reservedAmount, String currency,
        Instant expiresAt) {

    public DispatchPermit {
        Objects.requireNonNull(permitId, "permitId");
        Objects.requireNonNull(planDigest, "planDigest");
        Objects.requireNonNull(snapshotRef, "snapshotRef");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(settingsFingerprint, "settingsFingerprint");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(payloadDigest, "payloadDigest");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    /** Whether the permit has expired at {@code now}. */
    public boolean expiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    /**
     * Whether a prepared request matches every bound value; the payload digest is recomputed from the bytes.
     *
     * @param settingsFingerprint the fingerprint of the settings the request is about to be sent under
     */
    public boolean covers(PreparedRequest prepared, String settingsFingerprint) {
        return provider == prepared.provider() && operation == prepared.operation()
                && destination.equals(prepared.destination()) && requestId.equals(prepared.requestId())
                && this.settingsFingerprint.equals(settingsFingerprint)
                && this.settingsFingerprint.equals(prepared.settingsFingerprint())
                && payloadDigest.equals(prepared.recomputeDigest());
    }
}
