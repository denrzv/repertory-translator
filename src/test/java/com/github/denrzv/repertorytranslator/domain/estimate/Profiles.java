package com.github.denrzv.repertorytranslator.domain.estimate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/** Fictitious test profiles. Every price here is invented for tests. */
final class Profiles {

    static final LocalDate DATE = LocalDate.parse("2026-12-01");
    static final String EUR = "EUR";
    static final String USD = "USD";

    private Profiles() {
    }

    static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    static EstimateProfile.Role character(String currency, String perMillion, Component... billed) {
        return new EstimateProfile.Role("example-mt", "example",
                new EstimateProfile.Price(PriceUnit.CHARACTER, currency, DATE, d(perMillion), null, null),
                Set.of(billed), null);
    }

    static EstimateProfile.Role token(String currency) {
        return new EstimateProfile.Role("example-llm", "example",
                new EstimateProfile.Price(PriceUnit.TOKEN, currency, DATE, null, d("1.00"), d("4.00")), null,
                new EstimateProfile.Tokens(d("3.0"), 400L, 20L, 80L));
    }

    static EstimateProfile.Assumptions assumptions() {
        return new EstimateProfile.Assumptions(d("1.3"), d("0.10"), d("0.05"), 2);
    }

    /** Translation in EUR per character, verification and repair in USD per token. */
    static EstimateProfile full() {
        return profile(assumptions(), character(EUR, "20.00", Component.SOURCE), token(USD), token(USD));
    }

    static EstimateProfile profile(EstimateProfile.Assumptions assumptions, EstimateProfile.Role translation,
            EstimateProfile.Role verification, EstimateProfile.Role repair) {
        Map<RoleName, EstimateProfile.Role> roles = new EnumMap<>(RoleName.class);
        put(roles, RoleName.TRANSLATION, translation);
        put(roles, RoleName.VERIFICATION, verification);
        put(roles, RoleName.REPAIR, repair);
        return new EstimateProfile("FICTITIOUS PRICES", new EstimateProfile.Batching(50L, 20_000L), assumptions,
                roles);
    }

    private static void put(Map<RoleName, EstimateProfile.Role> roles, RoleName name, EstimateProfile.Role role) {
        if (role != null) {
            roles.put(name, role);
        }
    }
}
