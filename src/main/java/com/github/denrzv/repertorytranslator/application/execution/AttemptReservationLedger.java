package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.accounting.ReservationLedger;
import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

/**
 * Adapts the M4 {@code application.provider.ReservationLedger} port to the persistent M5 accounting ledger for one
 * attempt (execute-translation-runs, design D15). There is one financial source of truth: every check and consume
 * runs on the caller's transaction-bound M5 ledger, bound to this attempt identity.
 */
public final class AttemptReservationLedger
        implements com.github.denrzv.repertorytranslator.application.provider.ReservationLedger {

    private final ReservationLedger ledger;
    private final AttemptRef attemptRef;

    public AttemptReservationLedger(ReservationLedger ledger, AttemptRef attemptRef) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.attemptRef = Objects.requireNonNull(attemptRef, "attemptRef");
    }

    @Override
    public Optional<Refusal> check(String reservationId, BudgetReservation.Scope scope, String currency,
            BigDecimal amount) {
        return ledger.check(reservationId, scope, money(currency, amount));
    }

    @Override
    public Optional<Refusal> consume(String reservationId, BudgetReservation.Scope scope, String currency,
            BigDecimal amount) {
        return ledger.consume(attemptRef, reservationId, scope, money(currency, amount));
    }

    private static Money money(String currency, BigDecimal amount) {
        MoneyRules.currency(currency);
        return MoneyRules.exact(new Money(amount, currency));
    }
}
