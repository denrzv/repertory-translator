package com.github.denrzv.repertorytranslator.domain.execution;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import java.time.Instant;
import java.util.Objects;

/**
 * One transmission attempt of one external operation (run-execution "Work item and attempt states"). Single use
 * applies to the attempt, not permanently to the request: a policy-authorized retry is a new attempt with a new
 * permit and a fresh reservation. {@code failureKind} and {@code reason} are null exactly when the attempt
 * succeeded; {@code reservationId}, {@code reservedAmount} and the identifier fields are null when not yet known.
 */
public record Attempt(int sequence, AttemptState state, Operation operation, String requestId, String reservationId,
        Money reservedAmount, FailureKind failureKind, String reason, BillingCertainty billingCertainty,
        int retryCount, Instant nextRetryTime, String providerRequestId, String traceId, String contractVersion,
        String settingsFingerprint, String payloadDigest) {

    /**
     * Compatibility constructor for values not yet persisted; a persisted attempt always carries its contract
     * version, settings fingerprint and prepared-payload digest.
     */
    public Attempt(int sequence, AttemptState state, Operation operation, String requestId, String reservationId,
            Money reservedAmount, FailureKind failureKind, String reason, BillingCertainty billingCertainty,
            int retryCount, Instant nextRetryTime, String providerRequestId, String traceId) {
        this(sequence, state, operation, requestId, reservationId, reservedAmount, failureKind, reason,
                billingCertainty, retryCount, nextRetryTime, providerRequestId, traceId, null, null, null);
    }

    public Attempt {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(billingCertainty, "billingCertainty");
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be at least 1");
        }
        if (retryCount < 0) {
            throw new IllegalArgumentException("retryCount must not be negative");
        }
    }
}
