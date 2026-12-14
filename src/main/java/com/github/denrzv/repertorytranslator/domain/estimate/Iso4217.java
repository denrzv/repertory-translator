package com.github.denrzv.repertorytranslator.domain.estimate;

import java.util.Currency;
import java.util.Set;
import java.util.stream.Collectors;

/** ISO 4217 alphabetic currency codes, as known to the Java standard library ({@link Currency}). */
public final class Iso4217 {

    private static final Set<String> CODES = Currency.getAvailableCurrencies().stream()
            .map(Currency::getCurrencyCode).collect(Collectors.toUnmodifiableSet());

    private Iso4217() {
    }

    /** Whether {@code code} is exactly an ISO 4217 alphabetic code, such as {@code EUR}; case-sensitive. */
    public static boolean isCode(String code) {
        return code != null && CODES.contains(code);
    }
}
