package com.github.denrzv.repertorytranslator.domain.provider;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * A budget reservation scoped to one plan (ID and digest), one provider and one operation, in one currency.
 * {@code amount} is the reserved total.
 */
public record BudgetReservation(String reservationId, Scope scope, String currency, BigDecimal amount) {

    /** What a reservation may pay for. */
    public record Scope(long planId, String planDigest, ProviderName provider, Operation operation) {

        public Scope {
            Objects.requireNonNull(planDigest, "planDigest");
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(operation, "operation");
        }
    }

    public BudgetReservation {
        Objects.requireNonNull(reservationId, "reservationId");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(amount, "amount");
        if (amount.signum() < 0) {
            throw new IllegalArgumentException("a reservation amount must not be negative");
        }
    }
}
