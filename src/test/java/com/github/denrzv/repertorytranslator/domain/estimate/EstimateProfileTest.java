package com.github.denrzv.repertorytranslator.domain.estimate;

import static com.github.denrzv.repertorytranslator.domain.estimate.Profiles.d;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EstimateProfileTest {

    private static void rejected(EstimateProfile profile, String message) {
        assertThatThrownBy(profile::validate).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }

    private static EstimateProfile withTranslation(EstimateProfile.Role role) {
        return Profiles.profile(Profiles.assumptions(), role, null, null);
    }

    private static EstimateProfile.Price price(String currency, String date) {
        return new EstimateProfile.Price(PriceUnit.CHARACTER, currency, date == null ? null
                : java.time.LocalDate.parse(date), d("1"), null, null);
    }

    @Test
    void validProfilesAndEmptySections() {
        assertThat(Profiles.full().validate()).isNotNull();
        assertThat(new EstimateProfile(null, null, null, null).validate().roles()).isEmpty();
    }

    @Test
    void invalidAssumptions() {
        rejected(Profiles.profile(new EstimateProfile.Assumptions(d("0"), null, null, null), null, null, null),
                "outputCodePointRatio must be positive");
        rejected(Profiles.profile(new EstimateProfile.Assumptions(null, d("1.1"), null, null), null, null, null),
                "highRiskShare must be between 0 and 1");
        rejected(Profiles.profile(new EstimateProfile.Assumptions(null, null, d("-0.1"), null), null, null, null),
                "repairShare must be between 0 and 1");
        rejected(Profiles.profile(new EstimateProfile.Assumptions(null, null, null, 3), null, null, null),
                "at most 2 repair attempts are allowed");
        rejected(new EstimateProfile(null, new EstimateProfile.Batching(0L, null), null, null),
                "maxItemsPerRequest must be positive");
    }

    @Test
    void invalidPrices() {
        rejected(withTranslation(new EstimateProfile.Role("p", "m", price(null, "2026-12-01"), Set.of(Component.SOURCE),
                null)), "currency is missing");
        rejected(withTranslation(new EstimateProfile.Role("p", "m", price("EU", "2026-12-01"),
                Set.of(Component.SOURCE), null)), "ISO 4217");
        rejected(withTranslation(new EstimateProfile.Role("p", "m", price("EUR", null), Set.of(Component.SOURCE),
                null)), "effectiveDate is missing");
        rejected(withTranslation(new EstimateProfile.Role("p", "m", new EstimateProfile.Price(PriceUnit.TOKEN, "EUR",
                Profiles.DATE, null, d("1"), null), null, null)), "outputPerMillion is missing");
        rejected(withTranslation(new EstimateProfile.Role("p", "m", new EstimateProfile.Price(PriceUnit.CHARACTER,
                "EUR", Profiles.DATE, d("1"), d("1"), null), Set.of(Component.SOURCE), null)),
                "inputPerMillion does not belong");
        rejected(withTranslation(new EstimateProfile.Role("p", "m", price("EUR", "2026-12-01"), null,
                Profiles.token("EUR").tokens())), "tokens is allowed only on TOKEN roles");
        rejected(withTranslation(new EstimateProfile.Role("p", "m", Profiles.token("EUR").price(),
                Set.of(Component.SOURCE), null)), "billedComponents is allowed only on CHARACTER roles");
        rejected(withTranslation(new EstimateProfile.Role("p", "m", Profiles.token("EUR").price(), null,
                new EstimateProfile.Tokens(d("0"), null, null, null))), "codePointsPerToken must be positive");
    }

    @Test
    void currencyMustBeAnActualIso4217Code() {
        // Well-formed three-letter codes that ISO 4217 does not assign, and a lower-case form of a real code.
        for (String code : new String[] {"ABC", "EUX", "QQQ", "eur", "Eur", "EURO", ""}) {
            rejected(withTranslation(new EstimateProfile.Role("p", "m", price(code, "2026-12-01"),
                    Set.of(Component.SOURCE), null)), "currency must be an ISO 4217 code");
        }
        for (String code : new String[] {"EUR", "USD", "JPY", "CHF", "GBP"}) {
            assertThat(withTranslation(new EstimateProfile.Role("p", "m", price(code, "2026-12-01"),
                    Set.of(Component.SOURCE), null)).validate()).as(code).isNotNull();
        }
        assertThat(Iso4217.isCode(null)).isFalse();
    }

    @Test
    void billedComponentNotValidForTheRole() {
        rejected(withTranslation(Profiles.character("EUR", "1", Component.SOURCE, Component.CANDIDATE)),
                "CANDIDATE is not an input of the translation role");
        EstimateProfile verification = new EstimateProfile(null, null, null, Map.of(RoleName.VERIFICATION,
                Profiles.character("EUR", "1", Component.HINTS)));
        rejected(verification, "HINTS is not an input of the verification role");
    }
}
