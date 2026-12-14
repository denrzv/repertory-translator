package com.github.denrzv.repertorytranslator.domain.accounting;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import java.time.Instant;
import java.util.Objects;

/**
 * One immutable accounting change (budget-accounting "Immutable events, projected balances"). The four ledger
 * balances are a projection of these events. {@code amount} is always positive; the kind decides its direction. The
 * reservation is addressed by its string ID and every event refers to one attempt.
 */
public record AccountingEvent(String reservationId, long sequence, Kind kind, Money amount, AttemptRef attemptRef,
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
        Objects.requireNonNull(reservationId, "reservationId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(attemptRef, "attemptRef");
        Objects.requireNonNull(recordedAt, "recordedAt");
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be at least 1");
        }
        MoneyRules.exact(amount);
        if (amount.amount().signum() < 0) {
            throw new IllegalArgumentException("an accounting event amount must not be negative");
        }
    }
}
