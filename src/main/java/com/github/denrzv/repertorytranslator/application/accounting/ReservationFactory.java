package com.github.denrzv.repertorytranslator.application.accounting;

import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;

/**
 * Creates a run's reservation from the owner-entered {@code --budget <CUR>:<amount>} value. The amount is
 * validated exactly as entered, before {@link Money} could round it.
 */
public final class ReservationFactory {

    /** Parses {@code <CUR>:<amount>} without rounding or negative values. */
    public Money parseBudget(String budget) {
        Money amount = MoneyRules.parseEntry(budget);
        if (amount.amount().signum() < 0) {
            throw new IllegalArgumentException("a budget must not be negative");
        }
        return amount;
    }

    /** Creates the reservation on the transaction-bound ledger. */
    public void create(ReservationLedger ledger, String reservationId, BudgetReservation.Scope scope, String budget) {
        ledger.create(reservationId, scope, parseBudget(budget));
    }
}
