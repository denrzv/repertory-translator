package com.github.denrzv.repertorytranslator.adapter.out.deepl;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.support.LoopbackDestinations;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestPermits;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** A loopback DeepL stub and an adapter bound to it, with recording synthetic credentials. */
final class DeepLStubs implements AutoCloseable {

    static final String TRANSLATE = "/v2/translate";
    static final List<String> SLEEP_WAKING = List.of("Sleep", "Waking");
    static final Clock CLOCK = Clock.fixed(TestPermits.NOW, ZoneOffset.UTC);

    final WireMockServer server = new WireMockServer(options().bindAddress(LoopbackDestinations.LOOPBACK)
            .dynamicPort());
    final RecordingCredentials credentials = new RecordingCredentials();
    final LoopbackDestinations policy;
    final DeepLProvider provider;

    DeepLStubs() {
        this(settings(50, 131_072, true));
    }

    DeepLStubs(DeepLSettings settings) {
        server.start();
        policy = new LoopbackDestinations(server.port());
        provider = new DeepLProvider(settings, DispatchSettings.DEFAULT, policy, credentials, CLOCK);
    }

    static DeepLSettings settings(int maxTexts, int maxBytes, boolean glossaries) {
        return settings(maxTexts, maxBytes, glossaries, false);
    }

    static DeepLSettings settings(int maxTexts, int maxBytes, boolean glossaries, boolean flatPathContext) {
        return new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", maxTexts, maxBytes, glossaries, 3, 2, 2,
                4, 1_048_576, flatPathContext);
    }

    static ProviderRequest request(List<String> context, String... sources) {
        return request(context.isEmpty() ? Strategy.FLAT_PATH : Strategy.TREE_LABEL, context, sources);
    }

    static ProviderRequest request(Strategy strategy, List<String> context, String... sources) {
        List<RequestItem> items = new ArrayList<>();
        for (int i = 0; i < sources.length; i++) {
            items.add(new RequestItem(ProviderRequest.key(i + 1), "e" + i + "0".repeat(63), "en", "ru",
                    strategy, sources[i], context, List.of(), List.of(), 0, List.of(), List.of(i + 1)));
        }
        return new ProviderRequest(ProviderRequest.id("d".repeat(64), ProviderName.DEEPL, "f".repeat(64), 1),
                ProviderName.DEEPL, 1, "en", "ru", items, null);
    }

    @Override
    public void close() {
        server.stop();
    }
}
