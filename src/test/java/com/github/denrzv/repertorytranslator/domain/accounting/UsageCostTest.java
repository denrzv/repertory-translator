package com.github.denrzv.repertorytranslator.domain.accounting;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.PriceUnit;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Task 2.3: cost only from provider usage fields; cached tokens priced as input and preserved separately. */
class UsageCostTest {

    private static final EstimateProfile.Price DEEPL_PRICE = new EstimateProfile.Price(PriceUnit.CHARACTER, "EUR",
            LocalDate.of(2026, 12, 1), new BigDecimal("400"), null, null);
    private static final EstimateProfile.Price OPENAI_PRICE = new EstimateProfile.Price(PriceUnit.TOKEN, "USD",
            LocalDate.of(2026, 12, 1), null, new BigDecimal("1.00"), new BigDecimal("4.00"));

    private static EstimateProfile.Role deeplRole() {
        return new EstimateProfile.Role("deepl", "quality_optimized", DEEPL_PRICE, null, null);
    }

    private static EstimateProfile.Role openAiRole() {
        return new EstimateProfile.Role("openai", "example-model", OPENAI_PRICE, null, null);
    }

    private static ProviderUsage usage(Long billed, Long input, Long cached, Long output, Long reasoning) {
        return new ProviderUsage(billed, input, cached, output, reasoning, "prov-1", "trace-1", null, null,
                List.of());
    }

    @Test
    void openAiCachedTokensArePricedAsInputAndPreservedSeparately() {
        ProviderUsage usage = usage(null, 1_000L, 300L, 200L, 0L);

        UsageCost cost = UsageCost.compute(ProviderName.OPENAI, usage, openAiRole());

        assertThat(cost.known()).isTrue();
        assertThat(cost.amount().text()).isEqualTo("0.001800");
        assertThat(cost.amount().text()).isNotEqualTo("0.002100");
        assertThat(cost.amount().text()).isNotEqualTo("0.002900");
        assertThat(UsageCost.reportedUsage(usage)).contains("\"inputTokens\":1000", "\"cachedTokens\":300",
                "\"outputTokens\":200");
    }

    @Test
    void deeplCostUsesBilledCharacters() {
        UsageCost cost = UsageCost.compute(ProviderName.DEEPL, usage(46L, null, null, null, null), deeplRole());

        assertThat(cost.known()).isTrue();
        assertThat(cost.amount().text()).isEqualTo("0.018400");
        assertThat(cost.amount().currency()).isEqualTo("EUR");
        assertThat(UsageCost.reportedUsage(usage(46L, null, null, null, null)))
                .isEqualTo("{\"billedCharacters\":46}");
    }

    @Test
    void missingOrInvalidUsageIsUnknownNeverZero() {
        assertThat(UsageCost.compute(ProviderName.DEEPL, usage(null, null, null, null, null), deeplRole()).known())
                .isFalse();
        assertThat(UsageCost.compute(ProviderName.DEEPL, usage(-1L, null, null, null, null), deeplRole()).known())
                .isFalse();
        assertThat(UsageCost.compute(ProviderName.DEEPL, usage(46L, 1L, null, null, null), deeplRole()).known())
                .isFalse();
        assertThat(UsageCost.compute(ProviderName.OPENAI, usage(null, 1_000L, 0L, null, 0L), openAiRole()).known())
                .isFalse();
        assertThat(UsageCost.compute(ProviderName.OPENAI, usage(null, null, 0L, 200L, 0L), openAiRole()).known())
                .isFalse();
        assertThat(UsageCost.compute(ProviderName.OPENAI, usage(null, 1_000L, 1_001L, 200L, 0L), openAiRole())
                .known()).isFalse();
        assertThat(UsageCost.compute(ProviderName.OPENAI, usage(null, 1_000L, 300L, 200L, 201L), openAiRole())
                .known()).isFalse();
        assertThat(UsageCost.reportedUsage(ProviderUsage.UNKNOWN)).isEqualTo("UNKNOWN");
    }

    @Test
    void calculatedCostsKeepConservativeCeilingRounding() {
        EstimateProfile.Price tiny = new EstimateProfile.Price(PriceUnit.CHARACTER, "EUR", LocalDate.of(2026, 12, 1),
                new BigDecimal("1"), null, null);
        EstimateProfile.Role role = new EstimateProfile.Role("deepl", "quality_optimized", tiny, null, null);

        UsageCost one = UsageCost.compute(ProviderName.DEEPL, usage(1L, null, null, null, null), role);
        UsageCost zero = UsageCost.compute(ProviderName.DEEPL, usage(0L, null, null, null, null), role);

        assertThat(one.known()).isTrue();
        assertThat(one.amount().text()).isEqualTo("0.000001");
        assertThat(zero.known()).isTrue();
        assertThat(zero.amount().text()).isEqualTo("0.000000");
    }

    @Test
    void overflowOrPriceMismatchIsUnknown() {
        EstimateProfile.Price huge = new EstimateProfile.Price(PriceUnit.CHARACTER, "EUR", LocalDate.of(2026, 12, 1),
                new BigDecimal("1000000000000000000000000000000"), null, null);
        EstimateProfile.Role hugeRole = new EstimateProfile.Role("deepl", "quality_optimized", huge, null, null);

        assertThat(UsageCost.compute(ProviderName.DEEPL, usage(46L, null, null, null, null), hugeRole).known())
                .isFalse();
        assertThat(UsageCost.compute(ProviderName.DEEPL, usage(46L, null, null, null, null), openAiRole()).known())
                .isFalse();
        assertThat(UsageCost.compute(ProviderName.DEEPL, usage(46L, null, null, null, null), null).known())
                .isFalse();
    }
}
