package com.github.denrzv.repertorytranslator.domain.accounting;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import java.util.Objects;

/**
 * A reservation's balance projection (budget-accounting "Ledger balances without double counting"). The four
 * balances satisfy {@code available = budget − settled − outstanding − unresolved}; {@code outstanding},
 * {@code settled} and {@code unresolved} are non-negative, all four share one currency, and {@code available} may
 * become negative when settled cost exceeds the seeded budget. Amounts are exact scale-6 values within signed
 * 64-bit minor units.
 */
public record BudgetReservationView(String reservationId, BudgetReservation.Scope scope, Money budget,
        Money outstanding, Money settled, Money unresolved) {

    public BudgetReservationView {
        Objects.requireNonNull(reservationId, "reservationId");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(budget, "budget");
        Objects.requireNonNull(outstanding, "outstanding");
        Objects.requireNonNull(settled, "settled");
        Objects.requireNonNull(unresolved, "unresolved");
        MoneyRules.exact(budget);
        MoneyRules.exact(outstanding);
        MoneyRules.exact(settled);
        MoneyRules.exact(unresolved);
        String currency = budget.currency();
        MoneyRules.sameCurrency(outstanding, currency);
        MoneyRules.sameCurrency(settled, currency);
        MoneyRules.sameCurrency(unresolved, currency);
        if (budget.amount().signum() < 0) {
            throw new IllegalArgumentException("a budget must not be negative");
        }
        requireNonNegative(outstanding, "outstanding");
        requireNonNegative(settled, "settled");
        requireNonNegative(unresolved, "unresolved");
    }

    /** The amount not yet reserved, which may be negative when settled cost exceeds the budget. */
    public Money available() {
        Money available = new Money(budget.amount().subtract(settled.amount()).subtract(outstanding.amount())
                .subtract(unresolved.amount()), budget.currency());
        return MoneyRules.exact(available);
    }

    private static void requireNonNegative(Money amount, String name) {
        if (amount.amount().signum() < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
    }
}
