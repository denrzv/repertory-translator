package com.github.denrzv.repertorytranslator.application.accounting;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import java.util.Objects;

/**
 * The persisted accounting state of one attempt, derived from its attempt-scoped immutable accounting events
 * together with its persisted run and attempt binding.
 */
public record AttemptAccounting(AttemptRef attemptRef, String requestId, Operation operation, String contractVersion,
        String settingsFingerprint, String payloadDigest, RunBinding runBinding, String reservationId,
        Money reservedAmount, String reservationCurrency, Phase phase, Money settledCost, Money heldAmount,
        boolean ownerSettled) {

    /** The accounting lifecycle of an attempt, derived from its events rather than stored redundantly. */
    public enum Phase {
        /** No accounting event exists for the attempt. */
        NONE,
        /** The conservative estimate is reserved in {@code outstanding}. */
        RESERVED,
        /** A not-transmitted outcome released the full reserve. */
        RELEASED,
        /** Reported usage settled a cost. */
        SETTLED,
        /** An unknown outcome moved the reserve to {@code unresolved}. */
        HELD,
        /** The owner resolved the held charge, either by release or by settlement. */
        RESOLVED
    }

    public AttemptAccounting {
        Objects.requireNonNull(attemptRef, "attemptRef");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(contractVersion, "contractVersion");
        Objects.requireNonNull(settingsFingerprint, "settingsFingerprint");
        Objects.requireNonNull(payloadDigest, "payloadDigest");
        Objects.requireNonNull(runBinding, "runBinding");
        Objects.requireNonNull(phase, "phase");
    }
}
