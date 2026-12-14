package com.github.denrzv.repertorytranslator.domain.accounting;

import com.github.denrzv.repertorytranslator.domain.estimate.Iso4217;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Exact scale-6 monetary rules for the ledger (budget-accounting "Ledger balances without double counting"):
 * currencies are never mixed, and amounts must be exact and fit signed 64-bit scale-6 minor units. Owner-entered
 * amounts are validated as entered, before {@link Money} would round them; calculated costs keep their conservative
 * ceiling rounding.
 */
public final class MoneyRules {

    public static final int SCALE = 6;
    private static final Pattern DECIMAL = Pattern.compile("\\d+(\\.\\d+)?");
    private static final String ENTRY = "an amount must be written as <CUR>:<amount>";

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

    /** Requires an ISO 4217 alphabetic currency code, or throws. */
    public static String currency(String code) {
        Objects.requireNonNull(code, "currency");
        if (!Iso4217.isCode(code)) {
            throw new IllegalArgumentException("unknown currency " + code + ": expected an ISO 4217 code");
        }
        return code;
    }

    /**
     * Validates an owner-entered decimal amount before {@link Money} constructs its value: it is never rounded,
     * must be non-negative, have at most {@value #SCALE} decimal places, use a known currency and fit signed
     * 64-bit scale-6 minor units.
     */
    public static Money exactAmount(String rawAmount, String currency) {
        Objects.requireNonNull(rawAmount, "amount");
        String text = rawAmount.strip();
        if (!DECIMAL.matcher(text).matches()) {
            throw new IllegalArgumentException("an owner-entered amount must be a non-negative decimal number");
        }
        currency(currency);
        return exactAmount(new BigDecimal(text), currency);
    }

    /** The {@link BigDecimal} form of {@link #exactAmount(String, String)}. */
    public static Money exactAmount(BigDecimal rawAmount, String currency) {
        Objects.requireNonNull(rawAmount, "amount");
        currency(currency);
        if (rawAmount.signum() < 0) {
            throw new IllegalArgumentException("an owner-entered amount must not be negative");
        }
        if (rawAmount.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException("an owner-entered amount must have at most " + SCALE
                    + " decimal places and is never rounded");
        }
        long minor;
        try {
            minor = rawAmount.movePointRight(SCALE).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("a monetary amount must fit signed 64-bit scale-6 minor units", e);
        }
        return fromMinor(minor, currency);
    }

    /** Parses the owner-entered {@code <CUR>:<amount>} form without rounding the amount. */
    public static Money parseEntry(String entry) {
        Objects.requireNonNull(entry, "amount");
        String[] parts = entry.strip().split(":", -1);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            throw new IllegalArgumentException(ENTRY);
        }
        return exactAmount(parts[1].strip(), currency(parts[0].strip()));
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
