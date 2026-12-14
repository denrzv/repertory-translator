package com.github.denrzv.repertorytranslator.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Task 10.1: the live smoke test's enablement, budget cap and fixture checks, verified offline. */
class LiveSmokeConfigTest {

    private static final String KEY_VALUE = "synthetic-not-a-key";

    private static LiveSmokeConfig.Decision decide(Map<String, String> properties, Map<String, String> environment) {
        return LiveSmokeConfig.decide(properties::get, environment::get);
    }

    private static Map<String, String> keys() {
        return Map.of("DEEPL_AUTH_KEY", KEY_VALUE, "OPENAI_API_KEY", KEY_VALUE);
    }

    private static Map<String, String> authorized(String provider, String budget) {
        Map<String, String> properties = new HashMap<>();
        properties.put(LiveSmokeConfig.PROVIDER, provider);
        properties.put(LiveSmokeConfig.AUTHORIZED, "true");
        properties.put(LiveSmokeConfig.BUDGET, budget);
        return properties;
    }

    @Test
    void credentialsAloneDoNotGoOnline() {
        LiveSmokeConfig.Decision decision = decide(Map.of(), keys());

        assertThat(decision.kind()).isEqualTo(LiveSmokeConfig.Decision.Kind.SKIP);
        assertThat(decision.reason()).doesNotContain(KEY_VALUE);
    }

    @Test
    void liveTestWithoutAuthorization() {
        for (String value : new String[] {null, "false", "yes"}) {
            Map<String, String> properties = authorized("deepl", "EUR:0.05");
            properties.put(LiveSmokeConfig.AUTHORIZED, value);
            assertThat(decide(properties, keys()).kind()).as(String.valueOf(value))
                    .isEqualTo(LiveSmokeConfig.Decision.Kind.SKIP);
        }
        Map<String, String> noBudget = authorized("deepl", null);
        assertThat(decide(noBudget, keys()).kind()).isEqualTo(LiveSmokeConfig.Decision.Kind.SKIP);
        assertThat(decide(authorized("deepl", "EUR:0.05"), Map.of()).kind())
                .as("no key").isEqualTo(LiveSmokeConfig.Decision.Kind.SKIP);
    }

    @Test
    void budgetAboveTheCap() {
        LiveSmokeConfig.Decision decision = decide(authorized("deepl", "EUR:0.11"), keys());

        assertThat(decision.kind()).isEqualTo(LiveSmokeConfig.Decision.Kind.FAIL);
        assertThat(decision.reason()).contains("compiled maximum of 0.10");
    }

    @Test
    void missingPriceOrModelFailsAndCompleteConfigurationRuns() {
        assertThat(decide(authorized("deepl", "EUR:0.05"), keys()).kind())
                .isEqualTo(LiveSmokeConfig.Decision.Kind.FAIL);
        Map<String, String> deepl = authorized("deepl", "EUR:0.05");
        deepl.put(LiveSmokeConfig.PRICE, "25.00");
        LiveSmokeConfig.Decision run = decide(deepl, keys());
        assertThat(run.kind()).isEqualTo(LiveSmokeConfig.Decision.Kind.RUN);
        assertThat(run.provider()).isEqualTo(ProviderName.DEEPL);
        Map<String, String> openAi = authorized("openai", "USD:0.10");
        openAi.put(LiveSmokeConfig.PRICE, "1.00:4.00");
        assertThat(decide(openAi, keys()).reason()).contains("model is required");
        openAi.put(LiveSmokeConfig.MODEL, "placeholder-model");
        assertThat(decide(openAi, keys()).kind()).isEqualTo(LiveSmokeConfig.Decision.Kind.RUN);
    }

    @Test
    void fixtureAltered() {
        assertThat(LiveSmokeConfig.fixtureProblem(SmokeTree.Part::bytes)).isNull();

        String problem = LiveSmokeConfig.fixtureProblem(part -> part == SmokeTree.DE
                ? new String(part.bytes(), StandardCharsets.UTF_8).replace("Schlaf", "Schlaff")
                        .getBytes(StandardCharsets.UTF_8) : part.bytes());

        assertThat(problem).contains("smoke-tree-de.jsonl", "pinned SHA-256");
        assertThat(List.of(SmokeTree.EN, SmokeTree.DE)).isEqualTo(SmokeTree.PARTS);
    }
}
