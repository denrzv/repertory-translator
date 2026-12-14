package com.github.denrzv.repertorytranslator.adapter.out.mock;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Task 4.1: the deterministic mock provider and its injected faults. */
class MockProviderTest {

    private static final ProviderRequest THREE = ProviderFixtures.request(ProviderName.MOCK, "early", "жжение",
            "night 🌙");

    private static ProviderOutcome send(MockProvider mock, ProviderRequest request) {
        return mock.send(mock.prepare(request, null), null);
    }

    private static MockProvider faulty(MockFault... faults) {
        return new MockProvider(DispatchSettings.DEFAULT, List.of(faults));
    }

    private static ProviderOutcome.Failed failed(ProviderOutcome outcome) {
        assertThat(outcome).isInstanceOf(ProviderOutcome.Failed.class);
        return (ProviderOutcome.Failed) outcome;
    }

    @Test
    void successfulOutcomeIsComplete() {
        MockProvider mock = new MockProvider(DispatchSettings.DEFAULT);
        PreparedRequest prepared = mock.prepare(THREE, null);

        ProviderOutcome outcome = mock.send(prepared, null);

        assertThat(outcome).isInstanceOf(ProviderOutcome.Translated.class);
        ProviderOutcome.Translated translated = (ProviderOutcome.Translated) outcome;
        assertThat(translated.translations()).containsOnlyKeys(THREE.items().stream()
                .map(i -> i.effectiveInputId()).toList());
        assertThat(translated.translations().get(THREE.items().get(1).effectiveInputId()))
                .isEqualTo("MOCK[ru]: еинежж");
        assertThat(translated.translations().get(THREE.items().get(2).effectiveInputId()))
                .as("code points, not UTF-16 units, are reversed").isEqualTo("MOCK[ru]: 🌙 thgin");
        assertThat(translated.meta().requestId()).isEqualTo(THREE.requestId());
        assertThat(translated.meta().provider()).isEqualTo(ProviderName.MOCK);
        assertThat(translated.meta().contractVersion()).isEqualTo(MockProvider.CONTRACT_VERSION);
        assertThat(translated.meta().settingsFingerprint()).isEqualTo(mock.settingsFingerprint());
        assertThat(translated.meta().payloadDigest()).isEqualTo(prepared.payloadDigest());
        assertThat(translated.billingCertainty()).isEqualTo(BillingCertainty.USAGE_REPORTED);
    }

    @Test
    void usageIsComputedFromTheRequest() {
        MockProvider mock = new MockProvider(DispatchSettings.DEFAULT);
        PreparedRequest prepared = mock.prepare(THREE, null);
        ProviderOutcome.Translated translated = (ProviderOutcome.Translated) mock.send(prepared, null);

        long outputBytes = translated.translations().values().stream()
                .mapToLong(t -> t.getBytes(StandardCharsets.UTF_8).length).sum();
        assertThat(translated.usage().billedCharacters()).isEqualTo(5 + 6 + 7);
        assertThat(translated.usage().inputTokens()).isEqualTo(Math.ceilDiv(prepared.bodyBytes(), 4));
        assertThat(translated.usage().outputTokens()).isEqualTo(Math.ceilDiv(outputBytes, 4));
        assertThat(mock.measure(THREE)).isEqualTo(prepared.bodyBytes());
    }

    @Test
    void repeatedMockRequests() {
        MockProvider mock = new MockProvider(DispatchSettings.DEFAULT);
        ProviderOutcome.Translated first = (ProviderOutcome.Translated) send(mock, THREE);
        ProviderOutcome.Translated second = (ProviderOutcome.Translated) send(mock, THREE);

        assertThat(second.translations()).isEqualTo(first.translations());
        assertThat(second.usage()).isEqualTo(first.usage());
        assertThat(first.translations().values()).allMatch(t -> t.startsWith("MOCK[ru]: "));
        assertThat(new MockProvider(DispatchSettings.DEFAULT).prepare(THREE, null).body())
                .isEqualTo(mock.prepare(THREE, null).body());
    }

    @Test
    void noRequestCache() {
        MockProvider mock = new MockProvider(DispatchSettings.DEFAULT);
        send(mock, THREE);
        send(mock, THREE);

        assertThat(mock.requestsReceived()).as("the identical request is received and computed again").isEqualTo(2);
    }

    @Test
    void injectedCardinalityFault() {
        ProviderOutcome.Failed failed = failed(send(faulty(MockFault.of(MockFault.Type.DROP_LAST)),
                ProviderFixtures.request(ProviderName.MOCK, "early", "late")));

        assertThat(failed.kind()).isEqualTo(FailureKind.INVALID_OUTPUT);
        assertThat(failed.reason()).isEqualTo(OutcomeReason.CARDINALITY_MISMATCH);
        assertThat(failed.usage().reported()).as("usage is kept").isTrue();
    }

    @Test
    void duplicateIsACardinalityMismatch() {
        assertThat(failed(send(faulty(MockFault.of(MockFault.Type.DUPLICATE_FIRST)), THREE)).reason())
                .isEqualTo(OutcomeReason.CARDINALITY_MISMATCH);
    }

    @Test
    void reorderedKeysStillMapToTheirInputs() {
        ProviderOutcome reordered = send(faulty(MockFault.of(MockFault.Type.REORDER)), THREE);

        assertThat(reordered).isEqualTo(send(new MockProvider(DispatchSettings.DEFAULT), THREE));
    }

    @Test
    void emptyTranslationRejected() {
        ProviderOutcome.Failed failed = failed(send(faulty(MockFault.of(MockFault.Type.EMPTY_FIRST)), THREE));

        assertThat(failed.reason()).isEqualTo(OutcomeReason.EMPTY_TRANSLATION);
        assertThat(failed.usage().reported()).isTrue();
        assertThat(failed.billingCertainty()).isEqualTo(BillingCertainty.USAGE_REPORTED);
    }

    @Test
    void typedFailure() {
        ProviderOutcome.Failed failed = failed(send(faulty(MockFault.failure(FailureKind.RATE_LIMITED,
                OutcomeReason.MOCK_FAILURE)), THREE));

        assertThat(failed.kind()).isEqualTo(FailureKind.RATE_LIMITED);
        assertThat(failed.reason()).isEqualTo(OutcomeReason.MOCK_FAILURE);
        assertThat(failed.billingCertainty()).isEqualTo(BillingCertainty.UNKNOWN);
    }

    @Test
    void delay() {
        long start = System.nanoTime();
        ProviderOutcome outcome = send(faulty(MockFault.delay(Duration.ofMillis(50))), THREE);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(50));
        assertThat(outcome).isInstanceOf(ProviderOutcome.Translated.class);
    }

    @Test
    void bodyCarriesOnlyLabelData() {
        String body = new String(new MockProvider(DispatchSettings.DEFAULT).prepare(THREE, null).body(),
                StandardCharsets.UTF_8);

        assertThat(body).contains("\"key\":\"k1\"", "\"text\":\"early\"", "\"context\":[\"Sleep\"]")
                .doesNotContain("input-", "effective");
    }
}
