package com.github.denrzv.repertorytranslator.domain.accounting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Task 1.2: reservation balance projection, accounting events, usage events and held charges. */
class AccountingValuesTest {

    private static final String DIGEST = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final AttemptRef ATTEMPT = new AttemptRef(1, 1, 1, Operation.TRANSLATE);

    private static Money usd(String amount) {
        return new Money(new BigDecimal(amount), "USD");
    }

    private static BudgetReservation.Scope scope() {
        return new BudgetReservation.Scope(4, DIGEST, ProviderName.DEEPL, Operation.TRANSLATE);
    }

    @Test
    void availableIsBudgetMinusTheOtherThreeBalances() {
        BudgetReservationView reservation = new BudgetReservationView("r1", scope(), usd("0.100000"),
                usd("0.010000"), usd("0.020000"), usd("0.005000"));
        assertThat(reservation.available().text()).isEqualTo("0.065000");
    }

    @Test
    void overageDrivesAvailableNegativeWithoutTruncatingCost() {
        BudgetReservationView reservation = new BudgetReservationView("r1", scope(), usd("0.100000"),
                usd("0.000000"), usd("0.103000"), usd("0.000000"));
        assertThat(reservation.available().text()).isEqualTo("-0.003000");
        assertThat(reservation.settled().text()).isEqualTo("0.103000");
    }

    @Test
    void negativeBalancesAreRejected() {
        assertThatThrownBy(() -> new BudgetReservationView("r1", scope(), usd("0.100000"), usd("-0.010000"),
                usd("0.000000"), usd("0.000000"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BudgetReservationView("r1", scope(), usd("-0.100000"), usd("0.000000"),
                usd("0.000000"), usd("0.000000"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mixedCurrenciesAreRejected() {
        Money eur = new Money(new BigDecimal("0.020000"), "EUR");
        assertThatThrownBy(() -> new BudgetReservationView("r1", scope(), usd("0.100000"), usd("0.000000"), eur,
                usd("0.000000"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("currency");
    }

    @Test
    void amountsBeyondSigned64BitMinorUnitsAreRejected() {
        Money overflow = new Money(new BigDecimal("9223372036854.775808"), "USD");
        assertThatThrownBy(() -> new BudgetReservationView("r1", scope(), overflow, usd("0.000000"), usd("0.000000"),
                usd("0.000000"))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("64-bit");
        assertThatThrownBy(() -> new AccountingEvent("r1", 1, AccountingEvent.Kind.SETTLE, overflow, ATTEMPT, null,
                NOW)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("64-bit");
        assertThat(new BudgetReservationView("r1", scope(), usd("0.100000"), usd("0.000000"), usd("0.100000"),
                usd("0.000000")).available().text()).isEqualTo("0.000000");
    }

    @Test
    void moneyRulesRoundTripExactMinorUnits() {
        assertThat(MoneyRules.toMinor(usd("0.000001"))).isEqualTo(1L);
        assertThat(MoneyRules.toMinor(usd("-0.003000"))).isEqualTo(-3_000L);
        assertThat(MoneyRules.fromMinor(-3_000L, "USD").text()).isEqualTo("-0.003000");
        assertThat(MoneyRules.fromMinor(7_050L, "USD").text()).isEqualTo("0.007050");
        assertThatThrownBy(() -> MoneyRules.toMinor(new Money(new BigDecimal("9223372036854.775808"), "USD")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("64-bit");
    }

    @Test
    void accountingEventAmountMustNotBeNegative() {
        AccountingEvent event = new AccountingEvent("r1", 1, AccountingEvent.Kind.RESERVE, usd("0.007050"), ATTEMPT,
                null, NOW);
        assertThat(event.kind()).isEqualTo(AccountingEvent.Kind.RESERVE);
        assertThat(event.reservationId()).isEqualTo("r1");
        assertThatThrownBy(() -> new AccountingEvent("r1", 1, AccountingEvent.Kind.SETTLE, usd("-0.000001"), ATTEMPT,
                null, NOW)).isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    void ownerEnteredAmountsAreValidatedBeforeMoneyRounding() {
        assertThat(MoneyRules.parseEntry("USD:0.0060000").text()).isEqualTo("0.006000");
        assertThat(MoneyRules.parseEntry("USD:0").text()).isEqualTo("0.000000");
        assertThatThrownBy(() -> MoneyRules.parseEntry("USD:0.0000001"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("never rounded");
        assertThatThrownBy(() -> MoneyRules.parseEntry("USD:-0.010000"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MoneyRules.parseEntry("USD:9223372036854.775808"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("64-bit");
        assertThatThrownBy(() -> MoneyRules.parseEntry("usd:0.010000"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("currency");
        assertThatThrownBy(() -> MoneyRules.parseEntry("USD"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void heldChargeAndUsageEventCarryTheirAttemptIdentity() {
        UnresolvedCharge charge = new UnresolvedCharge(ATTEMPT, "rq-1", "prov-1", "trace-1", usd("0.010000"));
        assertThat(charge.attemptRef()).isEqualTo(ATTEMPT);
        assertThat(charge.amount().text()).isEqualTo("0.010000");
        assertThatThrownBy(() -> new UnresolvedCharge(ATTEMPT, "rq-1", null, null, usd("-0.010000")))
                .isInstanceOf(IllegalArgumentException.class);

        UsageEvent usage = new UsageEvent(ATTEMPT, 1, "rq-1", ProviderName.DEEPL, "deepl-translate-v1", DIGEST,
                usd("0.010000"), "46", BillingCertainty.USAGE_REPORTED, null, null, "trace-1", NOW);
        assertThat(usage.attemptRef()).isEqualTo(ATTEMPT);
        assertThat(usage.reportedUsage()).isEqualTo("46");
        assertThat(usage.billingCertainty()).isEqualTo(BillingCertainty.USAGE_REPORTED);
    }
}
