package com.github.denrzv.repertorytranslator.adapter.out.deepl;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.application.provider.Contexts;
import com.github.denrzv.repertorytranslator.application.provider.RequestBuilder;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestPermits;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Task 5.1: the DeepL translate mapping against a loopback stub. */
class DeepLProviderTest {

    private static final String TRACE = "trace-7";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String NOTE = "Homeopathic repertory of symptoms, chapter \"%s\"."
            + " The entries are rubric headings listing a symptom and its details.";
    private DeepLStubs stubs = new DeepLStubs();

    @AfterEach
    void stop() {
        stubs.close();
    }

    private ProviderOutcome send(ProviderRequest request) {
        PreparedRequest prepared = stubs.provider.prepare(request, null);
        return stubs.provider.send(prepared, TestPermits.consumed(prepared));
    }

    private void reply(int status, String body) {
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).willReturn(aResponse().withStatus(status)
                .withHeader("X-Trace-ID", TRACE).withHeader("Content-Type", "application/json").withBody(body)));
    }

    private static ProviderOutcome.Failed failed(ProviderOutcome outcome) {
        assertThat(outcome).isInstanceOf(ProviderOutcome.Failed.class);
        return (ProviderOutcome.Failed) outcome;
    }

    private static String translations(String... texts) {
        StringBuilder json = new StringBuilder("{\"translations\":[");
        for (int i = 0; i < texts.length; i++) {
            json.append(i == 0 ? "" : ",").append("{\"detected_source_language\":\"EN\",\"text\":\"")
                    .append(texts[i]).append("\",\"billed_characters\":").append(i == 0 ? 5 : 4)
                    .append(",\"model_type_used\":\"quality_optimized\"}");
        }
        return json.append("]}").toString();
    }

    @Test
    void requestBody() throws IOException {
        reply(200, translations("рано", "поздно"));
        ProviderRequest request = DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early", "late");

        ProviderOutcome outcome = send(request);

        byte[] expected = Files.readAllBytes(Path.of("src/test/resources/providers/deepl-translate-request.json"));
        assertThat(stubs.provider.prepare(request, null).body()).isEqualTo(expected);
        stubs.server.verify(1, postRequestedFor(urlEqualTo(DeepLStubs.TRANSLATE))
                .withRequestBody(equalTo(new String(expected, StandardCharsets.UTF_8)))
                .withHeader("Authorization", equalTo("DeepL-Auth-Key synthetic-credential-sentinel")));
        assertThat(new String(expected, StandardCharsets.UTF_8)).doesNotContain("tag_handling",
                "custom_instructions", "style_id");
        assertThat(outcome).isInstanceOf(ProviderOutcome.Translated.class);
        assertThat(((ProviderOutcome.Translated) outcome).translations()).containsValues("рано", "поздно");
    }

    @Test
    void flatPathHasNoContext() {
        String body = new String(stubs.provider.prepare(DeepLStubs.request(List.of(), "Vertigo"), null).body(),
                StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("context");
    }

    @Test
    void flatPathsWithoutSettingSendNoContext() {
        reply(200, translations("Сон, глубокий", "Головокружение, утро"));
        ProviderRequest request = new RequestBuilder(stubs.provider).build(Contexts.plan()
                .item(List.of(), "Sleep, deep").item(List.of(), "Vertigo, morning").build())
                .requests().getFirst();
        PreparedRequest prepared = stubs.provider.prepare(request, null);
        String body = new String(prepared.body(), StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("context");
        assertThat(stubs.provider.send(prepared, TestPermits.consumed(prepared)))
                .isInstanceOf(ProviderOutcome.Translated.class);
        stubs.server.verify(1, postRequestedFor(urlEqualTo(DeepLStubs.TRANSLATE))
                .withRequestBody(equalTo(body)));
    }

    @Test
    void flatPathChapterContextGroupsByChapterAndSendsContext() {
        closeAndReplace(DeepLStubs.settings(50, 131_072, true, true));
        RequestBuilder.Build build = new RequestBuilder(stubs.provider).build(Contexts.plan()
                .item(List.of(), "Sleep, deep")
                .item(List.of(), "Sleep, chill, during")
                .item(List.of(), "Vertigo, morning").build());

        assertThat(build.requests()).hasSize(2);
        assertThat(build.requests().get(0).items()).extracting(RequestItem::source)
                .containsExactly("Sleep, deep", "Sleep, chill, during");
        assertThat(build.requests().get(1).items()).extracting(RequestItem::source)
                .containsExactly("Vertigo, morning");
        assertThat(DeepLProvider.FLAT_CONTEXT_NOTE).isEqualTo(NOTE);
        PreparedRequest sleep = stubs.provider.prepare(build.requests().get(0), null);
        PreparedRequest vertigo = stubs.provider.prepare(build.requests().get(1), null);
        String sleepBody = new String(sleep.body(), StandardCharsets.UTF_8);
        String vertigoBody = new String(vertigo.body(), StandardCharsets.UTF_8);
        assertThat(context(sleep)).isEqualTo(NOTE.formatted("Sleep"));
        assertThat(context(vertigo)).isEqualTo(NOTE.formatted("Vertigo"));
        assertThat(context(sleep)).doesNotContain("\n");
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).withRequestBody(equalTo(sleepBody))
                .willReturn(okJson(translations("Сон, глубокий", "Сон, озноб, днём"))));
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).withRequestBody(equalTo(vertigoBody))
                .willReturn(okJson(translations("Головокружение, утро"))));

        assertThat(stubs.provider.send(sleep, TestPermits.consumed(sleep)))
                .isInstanceOf(ProviderOutcome.Translated.class);
        assertThat(stubs.provider.send(vertigo, TestPermits.consumed(vertigo)))
                .isInstanceOf(ProviderOutcome.Translated.class);
        stubs.server.verify(1, postRequestedFor(urlEqualTo(DeepLStubs.TRANSLATE))
                .withRequestBody(equalTo(sleepBody)));
        stubs.server.verify(1, postRequestedFor(urlEqualTo(DeepLStubs.TRANSLATE))
                .withRequestBody(equalTo(vertigoBody)));
    }

    @Test
    void flatPathContextChangesRulesAndFingerprintOnlyWhenEnabled() {
        DeepLSettings off = DeepLStubs.settings(50, 131_072, true, false);
        DeepLSettings on = DeepLStubs.settings(50, 131_072, true, true);
        DeepLProvider offProvider = new DeepLProvider(off, DispatchSettings.DEFAULT, new OfficialDestinations(),
                new RecordingCredentials(), DeepLStubs.CLOCK);
        DeepLProvider onProvider = new DeepLProvider(on, DispatchSettings.DEFAULT, new OfficialDestinations(),
                new RecordingCredentials(), DeepLStubs.CLOCK);

        assertThat(offProvider.contract().ruleVersions()).containsExactly("deepl-translate-v1",
                "deepl-context-v1", "deepl-glossary-v2");
        assertThat(onProvider.contract().ruleVersions()).containsExactly("deepl-translate-v1",
                "deepl-context-v1", "deepl-glossary-v2", DeepLProvider.FLAT_CONTEXT_RULE);
        assertThat(onProvider.settingsFingerprint()).isNotEqualTo(offProvider.settingsFingerprint());
    }

    @Test
    void flatSegmentCarriesParentPathAsContext() throws IOException {
        reply(200, translations("во время менструации", "после ужина"));
        ProviderRequest request = DeepLStubs.request(Strategy.TREE_LABEL, List.of("Sleep, deep"),
                "menses, during", "dinner, after");
        PreparedRequest prepared = stubs.provider.prepare(request, null);
        String body = new String(prepared.body(), StandardCharsets.UTF_8);

        assertThat(context(prepared)).isEqualTo("Sleep, deep");
        assertThat(body).doesNotContain("Homeopathic repertory");
        assertThat(stubs.provider.send(prepared, TestPermits.consumed(prepared)))
                .isInstanceOf(ProviderOutcome.Translated.class);
        stubs.server.verify(1, postRequestedFor(urlEqualTo(DeepLStubs.TRANSLATE))
                .withRequestBody(equalTo(body)));
    }

    @Test
    void flatSegmentWithoutParentHasNoContextEvenWhenFlatPathContextEnabled() {
        closeAndReplace(DeepLStubs.settings(50, 131_072, true, true));
        ProviderRequest request = DeepLStubs.request(Strategy.TREE_LABEL, List.of(), "Sleep");
        String body = new String(stubs.provider.prepare(request, null).body(), StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("\"context\"");
        assertThat(body).doesNotContain("Homeopathic repertory");
    }

    @Test
    void flatSegmentParentContextWinsOverFlatPathChapterContext() {
        closeAndReplace(DeepLStubs.settings(50, 131_072, true, true));
        ProviderRequest request = DeepLStubs.request(Strategy.TREE_LABEL, List.of("Sleep, deep"),
                "menses, during");
        PreparedRequest prepared = stubs.provider.prepare(request, null);

        assertThat(context(prepared)).isEqualTo("Sleep, deep");
        assertThat(context(prepared)).doesNotContain("Homeopathic repertory");
    }

    @Test
    void treeLabelContextIsUnchangedWhenFlatPathContextEnabled() {
        closeAndReplace(DeepLStubs.settings(50, 131_072, true, true));
        PreparedRequest prepared = stubs.provider.prepare(
                DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early", "late"), null);

        assertThat(context(prepared)).isEqualTo("Sleep\nWaking");
    }

    private void closeAndReplace(DeepLSettings settings) {
        stubs.close();
        stubs = new DeepLStubs(settings);
    }

    private static String context(PreparedRequest prepared) {
        return MAPPER.readTree(prepared.body()).get("context").stringValue();
    }

    @Test
    void extraTranslation() {
        reply(200, translations("рано", "поздно", "лишнее"));

        ProviderOutcome.Failed failed = failed(send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early", "late")));

        assertThat(failed.kind()).isEqualTo(FailureKind.INVALID_OUTPUT);
        assertThat(failed.reason()).isEqualTo(OutcomeReason.CARDINALITY_MISMATCH);
    }

    @Test
    void emptyTranslationRejected() {
        reply(200, translations("рано", " ", "x"));

        ProviderOutcome.Failed failed = failed(send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early", "late",
                "x")));

        assertThat(failed.reason()).isEqualTo(OutcomeReason.EMPTY_TRANSLATION);
        assertThat(failed.usage().billedCharacters()).as("reported usage is kept").isEqualTo(13);
        assertThat(failed.billingCertainty()).isEqualTo(BillingCertainty.USAGE_REPORTED);
    }

    @Test
    void billedCharactersReported() {
        String text = "a".repeat(46);
        reply(200, "{\"translations\":[{\"detected_source_language\":\"EN\",\"text\":\"б\","
                + "\"billed_characters\":46,\"model_type_used\":\"quality_optimized\"}]}");

        ProviderOutcome.Translated translated = (ProviderOutcome.Translated) send(DeepLStubs.request(
                List.of("c".repeat(15), "d".repeat(15)), text));

        assertThat(translated.usage().billedCharacters()).isEqualTo(46);
        assertThat(translated.usage().model()).isEqualTo("quality_optimized");
        assertThat(translated.usage().discrepancies()).isEmpty();
        assertThat(translated.usage().traceId()).isEqualTo(TRACE);
    }

    @Test
    void billedCharactersDiscrepancyIsRecordedWithoutFailing() {
        reply(200, "{\"translations\":[{\"text\":\"б\",\"billed_characters\":50}]}");

        ProviderOutcome.Translated translated = (ProviderOutcome.Translated) send(DeepLStubs.request(
                DeepLStubs.SLEEP_WAKING, "a".repeat(46)));

        assertThat(translated.usage().discrepancies()).singleElement().asString().contains("50", "46");
    }

    @Test
    void usageMissingFromAResponse() {
        reply(200, "{\"translations\":[{\"text\":\"рано\"}]}");

        ProviderOutcome outcome = send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early"));

        assertThat(outcome).isInstanceOf(ProviderOutcome.Translated.class);
        assertThat(((ProviderOutcome.Translated) outcome).usage().billedCharacters()).isNull();
    }

    @Test
    void detectedSourceLanguageIsAWarning() {
        reply(200, "{\"translations\":[{\"detected_source_language\":\"DE\",\"text\":\"рано\"}]}");

        ProviderOutcome.Translated translated = (ProviderOutcome.Translated) send(DeepLStubs.request(
                DeepLStubs.SLEEP_WAKING, "early"));

        assertThat(translated.warnings()).containsExactly("k1: detected source language DE");
    }

    @Test
    void malformedResponses() {
        reply(200, "not json");
        assertThat(failed(send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early"))).reason())
                .isEqualTo(OutcomeReason.MALFORMED_JSON);
        reply(200, "{\"translations\":[{\"text\":7}]}");
        assertThat(failed(send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early"))).reason())
                .isEqualTo(OutcomeReason.MALFORMED_RESPONSE);
    }

    @Test
    void reportedUsageKeptWhenATranslationFieldIsInvalid() {
        reply(200, "{\"translations\":[{\"text\":null,\"billed_characters\":5}]}");

        ProviderOutcome.Failed failed = failed(send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early")));

        assertThat(failed.kind()).isEqualTo(FailureKind.INVALID_OUTPUT);
        assertThat(failed.reason()).isEqualTo(OutcomeReason.MALFORMED_RESPONSE);
        assertThat(failed.usage().billedCharacters()).as("reported usage is kept").isEqualTo(5);
        assertThat(failed.billingCertainty()).isEqualTo(BillingCertainty.USAGE_REPORTED);
    }

    @Test
    void quotaExhausted() {
        reply(456, "{\"message\":\"Quota exceeded\"}");

        ProviderOutcome.Failed failed = failed(send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early")));

        assertThat(failed.kind()).isEqualTo(FailureKind.QUOTA_EXHAUSTED);
        assertThat(failed.usage().traceId()).isEqualTo(TRACE);
        assertThat(failed.billingCertainty()).isEqualTo(BillingCertainty.UNKNOWN);
    }

    @Test
    void rateLimitIsReturnedNotRetried() {
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).willReturn(aResponse().withStatus(429)
                .withHeader("Retry-After", "7")));

        ProviderOutcome.Failed failed = failed(send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early")));

        assertThat(failed.kind()).isEqualTo(FailureKind.RATE_LIMITED);
        assertThat(failed.retryAfter()).isEqualTo(Duration.ofSeconds(7));
        stubs.server.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void retryAfterAsAnHttpDateAnd529() {
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).willReturn(aResponse().withStatus(529)
                .withHeader("Retry-After", "Mon, 14 Dec 2026 10:01:00 GMT")));

        ProviderOutcome.Failed failed = failed(send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early")));

        assertThat(failed.kind()).isEqualTo(FailureKind.RATE_LIMITED);
        assertThat(failed.retryAfter()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void statusMapping() {
        int[][] cases = {{413, 0}, {400, 0}, {403, 0}, {404, 0}, {500, 1}, {503, 1}, {504, 1}};
        for (int[] c : cases) {
            reply(c[0], "{\"message\":\"sentinel error body\"}");
            ProviderOutcome.Failed failed = failed(send(DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early")));
            assertThat(failed.kind()).as("status %s", c[0])
                    .isEqualTo(c[1] == 0 ? FailureKind.REJECTED : FailureKind.AMBIGUOUS);
            assertThat(failed.reason()).isEqualTo(OutcomeReason.status(c[0]));
            assertThat(failed.billingCertainty()).as("rejected request has unknown billing")
                    .isEqualTo(BillingCertainty.UNKNOWN);
            assertThat(failed.usage().traceId()).isEqualTo(TRACE);
        }
    }

    @Test
    void permitForAnotherPayloadDestinationOrSettings() {
        reply(200, translations("рано"));
        ProviderRequest request = DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early");
        PreparedRequest prepared = stubs.provider.prepare(request, null);
        DispatchPermit p = TestPermits.permit(prepared, prepared.payloadDigest());
        DispatchPermit otherDestination = new DispatchPermit(p.permitId(), p.planId(), p.planDigest(),
                p.snapshotRef(), p.operation(), p.provider(), Destination.https(DeepLSettings.FREE_HOST,
                        DeepLStubs.TRANSLATE), p.settingsFingerprint(), p.requestId(), p.payloadDigest(), null, null,
                null, p.expiresAt());
        DispatchPermit otherSettings = new DispatchPermit(p.permitId(), p.planId(), p.planDigest(), p.snapshotRef(),
                p.operation(), p.provider(), p.destination(), "b".repeat(64), p.requestId(), p.payloadDigest(), null,
                null, null, p.expiresAt());

        for (ConsumedPermit permit : List.of(TestPermits.forOtherPayload(prepared),
                new ConsumedPermit(otherDestination, TestPermits.NOW), new ConsumedPermit(otherSettings,
                        TestPermits.NOW))) {
            ProviderOutcome.Failed failed = failed(stubs.provider.send(prepared, permit));
            assertThat(failed.kind()).isEqualTo(FailureKind.NOT_SENT);
            assertThat(failed.reason()).isEqualTo(OutcomeReason.PERMIT_BINDING_MISMATCH);
            assertThat(failed.billingCertainty()).isEqualTo(BillingCertainty.NOT_TRANSMITTED);
        }
        assertThat(failed(stubs.provider.send(prepared, null)).reason()).isEqualTo(OutcomeReason.NO_PERMIT);
        stubs.server.verify(0, anyRequestedFor(anyUrl()));
        assertThat(stubs.credentials.reads()).isZero();
    }

    @Test
    void finalBodyOverTheLimitAfterGlossaryResolution() {
        ProviderRequest plain = DeepLStubs.request(DeepLStubs.SLEEP_WAKING, "early");
        int withoutGlossary = stubs.provider.prepare(plain, null).bodyBytes();
        stubs.close();
        stubs = new DeepLStubs(DeepLStubs.settings(50, withoutGlossary + 20, true));
        GlossaryEntrySet set = GlossaryEntrySet.of("en", "ru", List.of(ProviderFixtures.term("g1", "early",
                "рано")));
        ProviderRequest request = new ProviderRequest(plain.requestId(), plain.provider(), 1, "en", "ru",
                plain.items(), set);
        VerifiedGlossary glossary = new VerifiedGlossary("0f0e0d0c-0b0a-0908-0706-050403020100", "EN", "RU",
                set.contentDigest(), TestPermits.NOW);

        PreparedRequest prepared = stubs.provider.prepare(request, glossary);
        ProviderOutcome.Failed failed = failed(stubs.provider.send(prepared, TestPermits.consumed(prepared)));

        assertThat(prepared.exceedsLimit()).isTrue();
        assertThat(failed.kind()).isEqualTo(FailureKind.NOT_SENT);
        assertThat(failed.reason()).isEqualTo(OutcomeReason.REQUEST_TOO_LARGE);
        stubs.server.verify(0, anyRequestedFor(anyUrl()));
        assertThat(stubs.provider.measure(request)).as("the builder budgets the allowance")
                .isEqualTo(withoutGlossary + DeepLProvider.GLOSSARY_ID_ALLOWANCE);
    }

    @Test
    void itemWithHints() {
        ProviderRequest request = new com.github.denrzv.repertorytranslator.application.provider.RequestBuilder(
                stubs.provider).build(com.github.denrzv.repertorytranslator.application.provider.Contexts.plan()
                .item(DeepLStubs.SLEEP_WAKING, "early", List.of("hint-sentinel-one", "hint-sentinel-two"), List.of())
                .build()).requests().getFirst();

        String body = new String(stubs.provider.prepare(request, null).body(), StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("hint-sentinel");
        assertThat(request.items().getFirst().hints()).isEmpty();
        assertThat(request.items().getFirst().omittedHints()).isEqualTo(2);
    }
}
