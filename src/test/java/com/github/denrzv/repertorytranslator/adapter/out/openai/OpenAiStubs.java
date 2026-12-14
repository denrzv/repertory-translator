package com.github.denrzv.repertorytranslator.adapter.out.openai;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.support.LoopbackDestinations;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestPermits;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** A loopback OpenAI stub and an adapter bound to it, with recording synthetic credentials. */
final class OpenAiStubs implements AutoCloseable {

    static final String RESPONSES = "/v1/responses";
    static final String MODEL = "example-model";
    static final Clock CLOCK = Clock.fixed(TestPermits.NOW, ZoneOffset.UTC);

    final WireMockServer server = new WireMockServer(options().bindAddress(LoopbackDestinations.LOOPBACK)
            .dynamicPort());
    final RecordingCredentials credentials = new RecordingCredentials();
    final OpenAiProvider provider;

    OpenAiStubs() {
        this(settings(null, null));
    }

    OpenAiStubs(OpenAiSettings settings) {
        server.start();
        provider = new OpenAiProvider(settings, DispatchSettings.DEFAULT, new LoopbackDestinations(server.port()),
                credentials, CLOCK);
    }

    static OpenAiSettings settings(String reasoningEffort, BigDecimal temperature) {
        return new OpenAiSettings(MODEL, 2000, 50, 200_000, 50L, reasoningEffort, temperature, null, 1, 1, 2,
                1_048_576);
    }

    static RequestItem item(int n, String source, List<EffectiveInput.Term> glossary, List<String> hints) {
        return new RequestItem(ProviderRequest.key(n), "e" + n + "0".repeat(63), "en", "ru", Strategy.TREE_LABEL,
                source, List.of("Sleep", "Waking"), glossary, hints, 0, List.of(), List.of(n));
    }

    static ProviderRequest request(String... sources) {
        List<RequestItem> items = new ArrayList<>();
        for (int i = 0; i < sources.length; i++) {
            items.add(item(i + 1, sources[i], List.of(), List.of()));
        }
        return request(items);
    }

    static ProviderRequest request(List<RequestItem> items) {
        return new ProviderRequest(ProviderRequest.id("d".repeat(64), ProviderName.OPENAI, "f".repeat(64), 1),
                ProviderName.OPENAI, 1, "en", "ru", items, null);
    }

    @Override
    public void close() {
        server.stop();
    }
}
