package com.github.denrzv.repertorytranslator.domain.accounting;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import java.time.Instant;
import java.util.Objects;

/**
 * One immutable accounting change (budget-accounting "Immutable events, projected balances"). The four ledger
 * balances are a projection of these events. {@code amount} is always positive; the kind decides its direction.
 * {@code attemptRef} and {@code reason} are set for events that tie to an attempt or an owner decision.
 */
public record AccountingEvent(long reservationId, long sequence, Kind kind, Money amount, String attemptRef,
        String reason, Instant recordedAt) {

    /** The direction of an accounting change. */
    public enum Kind {
        RESERVE,
        RELEASE,
        SETTLE,
        HOLD,
        RESOLVE
    }

    public AccountingEvent {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(recordedAt, "recordedAt");
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be at least 1");
        }
        if (amount.amount().signum() < 0) {
            throw new IllegalArgumentException("an accounting event amount must not be negative");
        }
    }
}
