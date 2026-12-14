package com.github.denrzv.repertorytranslator.domain.accounting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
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
    void accountingEventAmountMustNotBeNegative() {
        AccountingEvent event = new AccountingEvent(1, 1, AccountingEvent.Kind.RESERVE, usd("0.007050"), "ref",
                null, NOW);
        assertThat(event.kind()).isEqualTo(AccountingEvent.Kind.RESERVE);
        assertThatThrownBy(() -> new AccountingEvent(1, 1, AccountingEvent.Kind.SETTLE, usd("-0.000001"), null, null,
                NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void heldChargeAndUsageEventCarryTheirIdentity() {
        UnresolvedCharge charge = new UnresolvedCharge(1, 1, 1, "rq-1", "prov-1", "trace-1", usd("0.010000"));
        assertThat(charge.amount().text()).isEqualTo("0.010000");
        assertThatThrownBy(() -> new UnresolvedCharge(1, 1, 1, "rq-1", null, null, usd("-0.010000")))
                .isInstanceOf(IllegalArgumentException.class);

        com.github.denrzv.repertorytranslator.domain.accounting.UsageEvent usage =
                new com.github.denrzv.repertorytranslator.domain.accounting.UsageEvent(1, 1, "rq-1",
                        Operation.TRANSLATE, ProviderName.DEEPL, "deepl-translate-v1", DIGEST, usd("0.010000"),
                        "46", com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty.USAGE_REPORTED,
                        null, null, "trace-1", NOW);
        assertThat(usage.reportedUsage()).isEqualTo("46");
        assertThat(usage.billingCertainty())
                .isEqualTo(com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty.USAGE_REPORTED);
    }
}
