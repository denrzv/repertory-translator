package com.github.denrzv.repertorytranslator.adapter.out;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.deepl.DeepLProvider;
import com.github.denrzv.repertorytranslator.adapter.out.openai.OpenAiProvider;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.provider.PlanDispatchContext;
import com.github.denrzv.repertorytranslator.application.provider.RequestBuilder;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.support.LoopbackDestinations;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.SmokeTree;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestPermits;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Task 9.1: the synthetic response fixtures replay through the adapters; the smoke tree is pinned and plannable. */
class ResponseFixturesTest {

    private static final Path DIRECTORY = Path.of("src/test/resources/providers");
    private static final Clock CLOCK = Clock.fixed(TestPermits.NOW, ZoneOffset.UTC);

    private final WireMockServer server = new WireMockServer(options().bindAddress(LoopbackDestinations.LOOPBACK)
            .dynamicPort());

    @TempDir
    Path workspace;

    @AfterEach
    void stop() {
        server.stop();
    }

    private static String fixture(String name) throws IOException {
        return Files.readString(DIRECTORY.resolve(name));
    }

    private ProviderOutcome replay(TranslationProvider provider, String path, int status, String body) {
        server.stubFor(post(urlEqualTo(path)).willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", "application/json").withBody(body)));
        List<RequestItem> items = List.of(item(1, "early"), item(2, "late"));
        ProviderName name = provider.contract().provider();
        ProviderRequest request = new ProviderRequest(ProviderRequest.id("d".repeat(64), name, "f".repeat(64), 1),
                name, 1, "en", "ru", items, null);
        PreparedRequest prepared = provider.prepare(request, null);
        return provider.send(prepared, TestPermits.consumed(prepared));
    }

    private static RequestItem item(int n, String source) {
        return new RequestItem(ProviderRequest.key(n), "e" + n + "0".repeat(63), "en", "ru", Strategy.TREE_LABEL,
                source, List.of("Sleep"), List.of(), List.of(), 0, List.of(), List.of(n));
    }

    @Test
    void responseFixturesReplay() throws IOException {
        server.start();
        LoopbackDestinations loopback = new LoopbackDestinations(server.port());
        RecordingCredentials credentials = new RecordingCredentials();
        DeepLProvider deepl = new DeepLProvider(ProviderFixtures.deepl(), DispatchSettings.DEFAULT, loopback,
                credentials, CLOCK);
        OpenAiProvider openAi = new OpenAiProvider(new OpenAiSettings("example-model", 2000, 50, 200_000, null, null,
                null, null, 1, 1, 2, 1_048_576), DispatchSettings.DEFAULT, loopback, credentials, CLOCK);

        ProviderOutcome.Translated translated = (ProviderOutcome.Translated) replay(deepl, "/v2/translate", 200,
                fixture("deepl-translate-response.json"));
        assertThat(translated.translations()).containsValues("рано", "поздно");
        assertThat(translated.usage().billedCharacters()).isEqualTo(9);
        assertThat(((ProviderOutcome.Failed) replay(deepl, "/v2/translate", 456, fixture("deepl-error-456.json")))
                .kind()).isEqualTo(FailureKind.QUOTA_EXHAUSTED);

        ProviderOutcome.Translated completed = (ProviderOutcome.Translated) replay(openAi, "/v1/responses", 200,
                fixture("openai-responses-completed.json"));
        assertThat(completed.translations()).containsValues("рано", "поздно");
        assertThat(completed.usage().reasoningTokens()).isEqualTo(1024);
        ProviderOutcome.Failed quota = (ProviderOutcome.Failed) replay(openAi, "/v1/responses", 429,
                fixture("openai-error-insufficient-quota.json"));
        assertThat(quota.kind()).isEqualTo(FailureKind.QUOTA_EXHAUSTED);
        assertThat(quota.reason()).isEqualTo("insufficient_quota");
        assertThat(fixture("deepl-glossary-created.json")).contains("\"entry_count\":2", "\"glossary_id\"");
    }

    @Test
    void smokeTreesArePinnedAndPlanBothLanguagePairs() throws IOException {
        DeepLProvider deepl = new DeepLProvider(ProviderFixtures.deepl(), DispatchSettings.DEFAULT,
                new LoopbackDestinations(1), new RecordingCredentials(), CLOCK);
        Path ws = workspace.resolve("ws");
        int labels = 0;
        for (SmokeTree.Part part : SmokeTree.PARTS) {
            byte[] bytes = part.bytes();
            assertThat(part.verified(bytes)).as(part.dataset()).isTrue();
            assertThat(part.verified(new String(bytes, StandardCharsets.UTF_8).replace("e", "E")
                    .getBytes(StandardCharsets.UTF_8))).as("altered").isFalse();
            Path tree = Files.write(workspace.resolve(part.dataset() + ".jsonl"), bytes);
            TestImports.importService().importSnapshot(new ImportRequest("jsonl", part.dataset(), tree, ws, null,
                    null, List.of(ProviderPlans.PERMITTED)));
            PlanDispatchContext context = ProviderPlans.context(ws,
                    ProviderPlans.create(part.dataset(), ws, null).planId());
            List<ProviderRequest> requests = new RequestBuilder(deepl).build(context).requests();
            labels += context.items().size();
            assertThat(requests).as(part.dataset()).isNotEmpty()
                    .allSatisfy(r -> assertThat(r.targetLanguage()).isEqualTo("ru"));
        }
        assertThat(labels).as("all four labels are provider items").isEqualTo(4);
    }
}
