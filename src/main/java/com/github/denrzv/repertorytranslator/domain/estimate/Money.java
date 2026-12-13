package com.github.denrzv.repertorytranslator.domain.estimate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** An amount in one ISO 4217 currency, rounded up to scale {@value #SCALE}. Currencies are never converted. */
public record Money(BigDecimal amount, String currency) {

    public static final int SCALE = 6;
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    public Money {
        Objects.requireNonNull(currency, "currency");
        amount = amount.setScale(SCALE, RoundingMode.CEILING);
    }

    /** {@code quantity × pricePerMillion / 1,000,000}, computed exactly and rounded up. */
    public static Money perMillion(long quantity, BigDecimal pricePerMillion, String currency) {
        BigDecimal exact = BigDecimal.valueOf(quantity).multiply(pricePerMillion);
        return new Money(exact.divide(MILLION, SCALE, RoundingMode.CEILING), currency);
    }

    public Money plus(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException("currencies are never added: " + currency + " and " + other.currency);
        }
        return new Money(amount.add(other.amount), currency);
    }

    /** The amount as a plain decimal string. */
    public String text() {
        return amount.toPlainString();
    }
}
