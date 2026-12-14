package com.github.denrzv.repertorytranslator.domain.provider;

import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.FINGERPRINT;
import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Tasks 1.1: requests, prepared payloads, outcomes and usage. */
class ProviderValuesTest {

    private static final String SECRET_SOURCE = "Sentinel source label";
    private static final String SECRET_TRANSLATION = "Сторожевой перевод";

    @Test
    void successfulOutcomeIsComplete() {
        ProviderRequest request = request(ProviderName.MOCK, "Sleep", "Waking", "Dreams");
        PreparedRequest prepared = ProviderFixtures.prepared(request, "{}");
        ProviderOutcome outcome = ProviderOutcome.positional(ProviderOutcome.Meta.of(prepared, "mock-v1"), request,
                List.of("a", "b", "c"), ProviderUsage.UNKNOWN, List.of());

        assertThat(outcome).isInstanceOf(ProviderOutcome.Translated.class);
        ProviderOutcome.Translated translated = (ProviderOutcome.Translated) outcome;
        assertThat(translated.translations()).containsOnlyKeys("input-Sleep", "input-Waking", "input-Dreams");
        assertThat(translated.meta().requestId()).isEqualTo(request.requestId());
        assertThat(translated.meta().provider()).isEqualTo(ProviderName.MOCK);
        assertThat(translated.meta().contractVersion()).isEqualTo("mock-v1");
        assertThat(translated.meta().settingsFingerprint()).isEqualTo(FINGERPRINT);
        assertThat(translated.meta().payloadDigest()).isEqualTo(prepared.payloadDigest());
    }

    @Test
    void failureCarriesNoPartialResults() {
        ProviderRequest request = request(ProviderName.DEEPL, "Sleep", "Waking", "Dreams");
        ProviderUsage usage = new ProviderUsage(17L, null, null, null, null, null, "trace", null, null, List.of());
        ProviderOutcome outcome = ProviderOutcome.positional(meta(request), request, List.of("a", "b"), usage,
                List.of());

        assertThat(outcome).isInstanceOfSatisfying(ProviderOutcome.Failed.class, failed -> {
            assertThat(failed.kind()).isEqualTo(FailureKind.INVALID_OUTPUT);
            assertThat(failed.reason()).isEqualTo(OutcomeReason.CARDINALITY_MISMATCH);
            assertThat(failed.usage().billedCharacters()).isEqualTo(17L);
        });
    }

    @Test
    void emptyTranslationRejectedAndKeySetChecked() {
        ProviderRequest request = request(ProviderName.OPENAI, "Sleep", "Waking", "Dreams");
        Map<String, String> byKey = new LinkedHashMap<>(Map.of("k1", "a", "k2", "  ", "k3", "c"));
        assertThat(((ProviderOutcome.Failed) ProviderOutcome.keyed(meta(request), request, byKey,
                ProviderUsage.UNKNOWN, List.of())).reason()).isEqualTo(OutcomeReason.EMPTY_TRANSLATION);
        assertThat(((ProviderOutcome.Failed) ProviderOutcome.keyed(meta(request), request, Map.of("k1", "a"),
                ProviderUsage.UNKNOWN, List.of())).reason()).isEqualTo(OutcomeReason.KEY_SET_MISMATCH);
    }

    @Test
    void callerMutatesTheBodyArray() {
        byte[] body = "{\"text\":[\"Sleep\"]}".getBytes(StandardCharsets.UTF_8);
        PreparedRequest prepared = new PreparedRequest(request(ProviderName.DEEPL, "Sleep"), Operation.TRANSLATE,
                Destination.https("api.deepl.com", "/v2/translate"), PreparedRequest.POST, body, FINGERPRINT, 100);
        String digest = prepared.payloadDigest();

        body[2] = 'X';
        byte[] returned = prepared.body();
        returned[3] = 'Y';

        assertThat(prepared.payloadDigest()).isEqualTo(digest);
        assertThat(prepared.recomputeDigest()).isEqualTo(digest);
        assertThat(new String(prepared.body(), StandardCharsets.UTF_8)).isEqualTo("{\"text\":[\"Sleep\"]}");
    }

    @Test
    void sameEffectiveInputDifferentProviders() {
        ProviderRequest deepl = request(ProviderName.DEEPL, "Sleep");
        ProviderRequest openai = request(ProviderName.OPENAI, "Sleep");
        PreparedRequest a = ProviderFixtures.prepared(deepl, "{\"text\":[\"Sleep\"]}");
        PreparedRequest b = new PreparedRequest(openai, Operation.TRANSLATE,
                Destination.https("api.openai.com", "/v1/responses"), PreparedRequest.POST,
                "{\"input\":\"Sleep\"}".getBytes(StandardCharsets.UTF_8), FINGERPRINT, 1000);

        assertThat(deepl.items().getFirst().effectiveInputId()).isEqualTo(openai.items().getFirst().effectiveInputId());
        assertThat(a.payloadDigest()).isNotEqualTo(b.payloadDigest());
    }

    @Test
    void payloadDigestCoversProviderOperationPathAndBody() {
        ProviderRequest request = request(ProviderName.DEEPL, "Sleep");
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        Destination pro = Destination.https("api.deepl.com", "/v2/translate");
        String base = PreparedRequest.digest(ProviderName.DEEPL, Operation.TRANSLATE, pro, body);

        assertThat(PreparedRequest.digest(ProviderName.OPENAI, Operation.TRANSLATE, pro, body)).isNotEqualTo(base);
        assertThat(PreparedRequest.digest(ProviderName.DEEPL, Operation.GLOSSARY_CREATE, pro, body)).isNotEqualTo(base);
        assertThat(PreparedRequest.digest(ProviderName.DEEPL, Operation.TRANSLATE,
                pro.withPath("/v3/glossaries", null), body)).isNotEqualTo(base);
        assertThat(PreparedRequest.digest(ProviderName.DEEPL, Operation.TRANSLATE, pro, "{ }".getBytes()))
                .isNotEqualTo(base);
        assertThat(PreparedRequest.digest(ProviderName.DEEPL, Operation.TRANSLATE,
                Destination.https("api-free.deepl.com", "/v2/translate"), body)).isEqualTo(base);
        assertThat(ProviderFixtures.prepared(request, "{}").exceedsLimit()).isFalse();
    }

    @Test
    void billingCertaintyPerFailureKind() {
        ProviderRequest request = request(ProviderName.OPENAI, "Sleep");
        ProviderUsage reported = new ProviderUsage(null, 10L, 0L, 5L, 0L, "resp", "req", "m", "default", List.of());
        for (FailureKind kind : FailureKind.values()) {
            ProviderOutcome.Failed unknown = new ProviderOutcome.Failed(meta(request), kind, "R", null, null);
            assertThat(unknown.billingCertainty()).isEqualTo(kind == FailureKind.NOT_SENT
                    ? BillingCertainty.NOT_TRANSMITTED : BillingCertainty.UNKNOWN);
            if (kind != FailureKind.NOT_SENT) {
                assertThat(new ProviderOutcome.Failed(meta(request), kind, "R", Duration.ofSeconds(3), reported)
                        .billingCertainty()).isEqualTo(BillingCertainty.USAGE_REPORTED);
            }
        }
        assertThatThrownBy(() -> new ProviderOutcome.Failed(meta(request), FailureKind.NOT_SENT, "R", null, reported))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void textFormsNeverContainSourceOrTranslation() {
        RequestItem item = ProviderFixtures.item(1, SECRET_SOURCE);
        ProviderRequest request = new ProviderRequest("rq", ProviderName.MOCK, 1, "en", "ru",
                List.of(new RequestItem("k1", "e".repeat(64), "en", "ru", item.strategy(), SECRET_SOURCE,
                        List.of(SECRET_SOURCE), List.of(ProviderFixtures.term("g1", SECRET_SOURCE, SECRET_TRANSLATION)),
                        List.of(SECRET_TRANSLATION), 0, List.of(), List.of(1))), null);
        PreparedRequest prepared = ProviderFixtures.prepared(request, "{\"text\":[\"" + SECRET_SOURCE + "\"]}");
        ProviderOutcome outcome = ProviderOutcome.positional(meta(request), request, List.of(SECRET_TRANSLATION),
                ProviderUsage.UNKNOWN, List.of());
        GlossaryEntrySet set = GlossaryEntrySet.of("en", "ru",
                List.of(ProviderFixtures.term("g1", SECRET_SOURCE, SECRET_TRANSLATION)));

        for (Object value : List.of(request, request.items().getFirst(), prepared, outcome, set,
                new Credential("secret-key-value"))) {
            assertThat(value.toString()).doesNotContain(SECRET_SOURCE).doesNotContain(SECRET_TRANSLATION)
                    .doesNotContain("secret-key-value");
        }
    }

    @Test
    void requestKeysAndIds() {
        ProviderRequest request = request(ProviderName.DEEPL, "Sleep", "Waking");
        assertThat(request.keys()).containsExactly("k1", "k2");
        assertThat(request.keyToInput()).containsExactly(Map.entry("k1", "input-Sleep"), Map.entry("k2", "input-Waking"));
        assertThat(request.requestId()).hasSize(32);
        assertThat(ProviderRequest.id("d", ProviderName.DEEPL, "f", 1))
                .isNotEqualTo(ProviderRequest.id("d", ProviderName.DEEPL, "f", 2))
                .isNotEqualTo(ProviderRequest.id("d", ProviderName.OPENAI, "f", 1))
                .isEqualTo(ProviderRequest.id("d", ProviderName.DEEPL, "f", 1));
        assertThatThrownBy(() -> new ProviderRequest("id", ProviderName.DEEPL, 1, "en", "ru",
                List.of(ProviderFixtures.item(2, "x")), null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static ProviderOutcome.Meta meta(ProviderRequest request) {
        return ProviderOutcome.Meta.of(ProviderFixtures.prepared(request, "{}"), "test-v1");
    }
}
