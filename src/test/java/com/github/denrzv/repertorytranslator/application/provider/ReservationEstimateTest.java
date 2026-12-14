package com.github.denrzv.repertorytranslator.application.provider;

import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.deepl;
import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.openai;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import org.junit.jupiter.api.Test;

/** Task 3.2: the conservative reservation estimate. */
class ReservationEstimateTest {

    private static PreparedRequest openAiBody(int bytes) {
        return new PreparedRequest(ProviderFixtures.request(ProviderName.OPENAI, "early"), Operation.TRANSLATE,
                Destination.https(OpenAiSettings.HOST, "/v1/responses"), PreparedRequest.POST, new byte[bytes],
                ProviderFixtures.FINGERPRINT, OpenAiSettings.MAX_BYTES);
    }

    private static OpenAiSettings openAi(Long overhead) {
        OpenAiSettings o = openai("example-model");
        return new OpenAiSettings(o.model(), 1000, o.maxItemsPerRequest(), o.maxRequestBytes(), overhead, null, null,
                null, 10, 60, 90, 1_048_576);
    }

    @Test
    void openAiEstimate() {
        ReservationEstimate.Result result = ReservationEstimate.of(Gates.tokenRole("openai", "example-model", "1.00",
                "4.00"), openAi(50L), openAiBody(3000));

        assertThat(result.refusals()).isEmpty();
        assertThat(result.estimate().amount().text()).isEqualTo("0.007050");
        assertThat(result.estimate().amount().currency()).isEqualTo("USD");
    }

    @Test
    void assumptionsStated() {
        ReservationEstimate estimate = ReservationEstimate.of(Gates.tokenRole("openai", "example-model", "1.00",
                "4.00"), openAi(50L), openAiBody(3000)).estimate();

        assertThat(estimate.assumptions()).containsExactly(ReservationEstimate.LABEL,
                ReservationEstimate.BYTES_PER_TOKEN, ReservationEstimate.OVERHEAD, ReservationEstimate.OUTPUT_CAP,
                ReservationEstimate.STANDARD_TIER);
        assertThat(ReservationEstimate.LABEL).contains("not a billing bound");
        assertThat(ReservationEstimate.OUTPUT_CAP).contains("reasoning");
    }

    @Test
    void deeplEstimateCountsTextCodePoints() {
        PreparedRequest prepared = ProviderFixtures.prepared(ProviderFixtures.request(ProviderName.DEEPL, "abcde",
                "жжение"), "{}");

        ReservationEstimate.Result result = ReservationEstimate.of(Gates.characterRole("deepl", "quality_optimized",
                "20.00", "EUR"), deepl(), prepared);

        assertThat(result.estimate().amount().text()).as("11 code points at 20 per million").isEqualTo("0.000220");
        assertThat(result.estimate().assumptions()).contains(ReservationEstimate.DEEPL_CHARACTERS);
    }

    @Test
    void noPrice() {
        assertThat(ReservationEstimate.of(null, deepl(), ProviderFixtures.prepared(ProviderFixtures.request(
                ProviderName.DEEPL, "a"), "{}")).refusals()).extracting(Refusal::reason)
                .containsExactly(RefusalReason.COST_UNKNOWN);
        assertThat(ReservationEstimate.of(Gates.tokenRole("openai", "example-model", "1.00", "4.00"), openAi(null),
                openAiBody(10)).refusals()).extracting(Refusal::reason).containsExactly(RefusalReason.COST_UNKNOWN);
    }

    @Test
    void overflowingEstimate() {
        assertThat(ReservationEstimate.of(Gates.tokenRole("openai", "example-model", "1.00", "4.00"),
                openAi(Long.MAX_VALUE), openAiBody(3000)).refusals()).extracting(Refusal::reason)
                .containsExactly(RefusalReason.COST_OVERFLOW);
        assertThat(ReservationEstimate.of(Gates.tokenRole("openai", "example-model", "1e30", "4.00"), openAi(50L),
                openAiBody(3000)).refusals()).extracting(Refusal::reason).containsExactly(RefusalReason.COST_OVERFLOW);
    }
}
