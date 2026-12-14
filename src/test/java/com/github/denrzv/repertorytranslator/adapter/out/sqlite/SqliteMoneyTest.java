package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Persistence-boundary money conversion: exact scale-6 minor units, checked against overflow (design D11). */
class SqliteMoneyTest {

    @Test
    void roundTripsExactMinorUnits() {
        assertThat(Values.moneyMinor(new Money(new BigDecimal("0.007050"), "USD"))).isEqualTo(7_050L);
        assertThat(Values.moneyMinor(new Money(new BigDecimal("-0.003000"), "USD"))).isEqualTo(-3_000L);
        assertThat(Values.money(7_050L, "USD").text()).isEqualTo("0.007050");
        assertThat(Values.money(-3_000L, "USD").text()).isEqualTo("-0.003000");
    }

    @Test
    void rejectsAmountsThatOverflowSigned64BitMinorUnits() {
        Money overflow = new Money(new BigDecimal("9223372036854.775808"), "USD");
        assertThatThrownBy(() -> Values.moneyMinor(overflow)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("64-bit");
    }
}
