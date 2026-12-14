package com.github.denrzv.repertorytranslator.adapter.out;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.denrzv.repertorytranslator.adapter.out.deepl.DeepLProvider;
import com.github.denrzv.repertorytranslator.adapter.out.openai.OpenAiProvider;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.support.LoopbackDestinations;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestPermits;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Task 7.3: at debug level the log names request ID, status and reason but no payload, body or credential. */
class PayloadRedactionTest {

    private static final String SOURCE = "sentinel-source-label";
    private static final String CONTEXT = "sentinel-context-label";
    private static final String BODY = "sentinel-error-body";
    private static final String KEY = "sentinel-response-key";
    private static final String LOCATION = "https://sentinel-location.example/v2/translate";
    private static final List<String> SENTINELS = List.of(SOURCE, CONTEXT, BODY, KEY, "sentinel-location",
            RecordingCredentials.VALUE);
    private static final String DEEPL = "/v2/translate";
    private static final String OPENAI = "/v1/responses";
    private static final String JSON = "application/json";
    private static final Clock CLOCK = Clock.fixed(TestPermits.NOW, ZoneOffset.UTC);

    private final WireMockServer server = new WireMockServer(options().bindAddress(LoopbackDestinations.LOOPBACK)
            .dynamicPort());
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private Level previous;
    private TranslationProvider deepl;
    private TranslationProvider openAi;

    @BeforeEach
    void start() {
        server.start();
        LoopbackDestinations loopback = new LoopbackDestinations(server.port());
        RecordingCredentials credentials = new RecordingCredentials();
        deepl = new DeepLProvider(ProviderFixtures.deepl(), DispatchSettings.DEFAULT, loopback, credentials, CLOCK);
        openAi = new OpenAiProvider(new OpenAiSettings("example-model", 2000, 50, 200_000, null, null, null, null, 1,
                1, 2, 1_048_576), DispatchSettings.DEFAULT, loopback, credentials, CLOCK);
        previous = root.getLevel();
        root.setLevel(Level.DEBUG);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void stop() {
        root.detachAppender(appender);
        root.setLevel(previous);
        server.stop();
    }

    private record Case(String name, TranslationProvider provider, String path, ResponseDefinitionBuilder reply,
            String status, String reason) {
    }

    private List<Case> cases() {
        String sentinelText = "{\"translations\":[{\"text\":\"" + SOURCE + "\"},{\"text\":\"" + BODY
                + "\"}]}";
        String output = "{\"" + KEY + "\":\"" + SOURCE + "\"}";
        String openAiReply = "{\"id\":\"resp_1\",\"status\":\"completed\",\"output\":[{\"type\":\"message\","
                + "\"content\":[{\"type\":\"output_text\",\"text\":" + quote(output) + "}]}],\"usage\":{}}";
        String refusal = "{\"id\":\"resp_2\",\"status\":\"completed\",\"output\":[{\"type\":\"message\","
                + "\"content\":[{\"type\":\"refusal\",\"refusal\":\"" + SOURCE + " " + BODY + "\"}]}]}";
        String error = "{\"error\":{\"message\":\"" + SOURCE + " " + BODY + "\",\"code\":\"invalid_request\"}}";
        return List.of(
                new Case("deepl malformed", deepl, DEEPL, json(200, sentinelText), "200", "CARDINALITY_MISMATCH"),
                new Case("deepl redirect", deepl, DEEPL, aResponse().withStatus(302).withHeader("Location", LOCATION),
                        "302", "UNEXPECTED_REDIRECT"),
                new Case("deepl 4xx", deepl, DEEPL, json(400, "{\"message\":\"" + SOURCE + " " + BODY + "\"}"),
                        "400", "HTTP_400"),
                new Case("deepl 5xx", deepl, DEEPL, json(503, BODY + " " + SOURCE), "503", "HTTP_503"),
                new Case("openai malformed", openAi, OPENAI, json(200, openAiReply), "200", "KEY_SET_MISMATCH"),
                new Case("openai refused", openAi, OPENAI, json(200, refusal), "200", "REFUSAL"),
                new Case("openai redirect", openAi, OPENAI, aResponse().withStatus(307)
                        .withHeader("Location", LOCATION), "307", "UNEXPECTED_REDIRECT"),
                new Case("openai 4xx", openAi, OPENAI, json(400, error), "400", "invalid_request"),
                new Case("openai 5xx", openAi, OPENAI, json(500, error), "500", "invalid_request"));
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status).withHeader("Content-Type", JSON).withHeader("x-request-id",
                "req_trace_1").withBody(body);
    }

    private static String quote(String text) {
        return "\"" + text.replace("\"", "\\\"") + "\"";
    }

    private static ProviderRequest request(ProviderName provider) {
        RequestItem item = new RequestItem(ProviderRequest.key(1), "e1" + "0".repeat(63), "en", "ru",
                Strategy.TREE_LABEL, SOURCE, List.of(CONTEXT), List.of(), List.of(), 0, List.of(), List.of(1));
        return new ProviderRequest(ProviderRequest.id("d".repeat(64), provider, "f".repeat(64), 1), provider, 1,
                "en", "ru", List.of(item), null);
    }

    @Test
    void malformedResponseAtDebugLevel() {
        for (Case c : cases()) {
            server.resetAll();
            server.stubFor(post(urlEqualTo(c.path())).willReturn(c.reply()));
            appender.list.clear();
            ProviderRequest request = request(c.provider().contract().provider());
            PreparedRequest prepared = c.provider().prepare(request, null);

            ProviderOutcome outcome = c.provider().send(prepared, TestPermits.consumed(prepared));

            assertThat(outcome).as(c.name()).isInstanceOf(ProviderOutcome.Failed.class);
            assertThat(((ProviderOutcome.Failed) outcome).reason()).as(c.name()).isEqualTo(c.reason());
            String log = log();
            assertThat(log).as(c.name()).contains(request.requestId(), c.status(), c.reason());
            for (String sentinel : SENTINELS) {
                assertThat(log).as(c.name() + " leaks " + sentinel).doesNotContain(sentinel);
            }
        }
    }

    /** The application's diagnostics, without the stub server's own logging. */
    private String log() {
        return appender.list.stream().filter(e -> e.getLoggerName().startsWith("com.github.denrzv"))
                .map(e -> e.getFormattedMessage() + (e.getThrowableProxy() == null ? ""
                        : " " + e.getThrowableProxy().getMessage()))
                .collect(Collectors.joining("\n"));
    }
}
