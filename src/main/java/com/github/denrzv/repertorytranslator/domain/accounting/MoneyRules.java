package com.github.denrzv.repertorytranslator.domain.accounting;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * Exact scale-6 monetary rules for the ledger (budget-accounting "Ledger balances without double counting"):
 * currencies are never mixed, and amounts must be exact and fit signed 64-bit scale-6 minor units.
 */
public final class MoneyRules {

    public static final int SCALE = 6;

    private MoneyRules() {
    }

    /** Requires the amount to be exact at scale 6 and to fit signed 64-bit minor units, or throws. */
    public static Money exact(Money money) {
        Objects.requireNonNull(money, "money");
        BigDecimal amount = money.amount();
        if (amount.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException("a monetary amount must be exact at scale " + SCALE);
        }
        toMinor(money);
        return money;
    }

    /** Requires {@code money} to be denominated in {@code currency}, or throws. */
    public static Money sameCurrency(Money money, String currency) {
        Objects.requireNonNull(money, "money");
        Objects.requireNonNull(currency, "currency");
        if (!currency.equals(money.currency())) {
            throw new IllegalArgumentException("currency mismatch: expected " + currency + " but was "
                    + money.currency());
        }
        return money;
    }

    /** Converts an exact amount to signed 64-bit scale-6 minor units, rejecting overflow. */
    public static long toMinor(Money money) {
        Objects.requireNonNull(money, "money");
        try {
            return money.amount().movePointRight(SCALE).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("a monetary amount must fit signed 64-bit scale-6 minor units", e);
        }
    }

    /** Reconstructs an exact amount from signed 64-bit scale-6 minor units. */
    public static Money fromMinor(long minorUnits, String currency) {
        return new Money(BigDecimal.valueOf(minorUnits, SCALE), Objects.requireNonNull(currency, "currency"));
    }
}
