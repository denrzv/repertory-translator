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
        return perMillion(priced(quantity, pricePerMillion), currency);
    }

    /**
     * {@code Σ(quantity × pricePerMillion) / 1,000,000}, rounded up once. Callers add the exact charges of one cost
     * line with {@link #priced(long, BigDecimal)} before rounding, so a line is never rounded per charge.
     */
    public static Money perMillion(BigDecimal pricedQuantity, String currency) {
        return new Money(pricedQuantity.divide(MILLION, SCALE, RoundingMode.CEILING), currency);
    }

    /** The exact, unrounded {@code quantity × pricePerMillion}. */
    public static BigDecimal priced(long quantity, BigDecimal pricePerMillion) {
        return BigDecimal.valueOf(quantity).multiply(pricePerMillion);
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
