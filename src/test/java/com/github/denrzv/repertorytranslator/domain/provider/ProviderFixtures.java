package com.github.denrzv.repertorytranslator.domain.provider;

import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Synthetic provider values for domain tests. */
public final class ProviderFixtures {

    public static final String PLAN_DIGEST = "a".repeat(64);
    public static final String FINGERPRINT = "f".repeat(64);

    private ProviderFixtures() {
    }

    public static RequestItem item(int n, String source) {
        return new RequestItem(ProviderRequest.key(n), "input-" + source, "en", "ru", Strategy.TREE_LABEL, source,
                List.of("Sleep"), List.of(), List.of(), 0, List.of(), List.of(n));
    }

    public static ProviderRequest request(ProviderName provider, String... sources) {
        List<RequestItem> items = new ArrayList<>();
        for (int i = 0; i < sources.length; i++) {
            items.add(item(i + 1, sources[i]));
        }
        return new ProviderRequest(ProviderRequest.id(PLAN_DIGEST, provider, FINGERPRINT, 1), provider, 1, "en", "ru",
                items, null);
    }

    public static PreparedRequest prepared(ProviderRequest request, String body) {
        return new PreparedRequest(request, Operation.TRANSLATE, Destination.https("api.deepl.com", "/v2/translate"),
                PreparedRequest.POST, body.getBytes(StandardCharsets.UTF_8), FINGERPRINT, 131_072);
    }

    public static ProviderContract contract(ProviderName provider) {
        return new ProviderContract(provider, provider.id() + "-contract-v1", LocalDate.of(2026, 12, 13),
                List.of("rule-v1"), provider == ProviderName.OPENAI ? "0".repeat(64) : null);
    }

    public static DeepLSettings deepl() {
        return new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", 50, 131_072, true, 3, 10, 60, 90,
                1_048_576);
    }

    public static OpenAiSettings openai(String model) {
        return new OpenAiSettings(model, 2000, 50, 200_000, 50L, null, null, null, 10, 60, 90, 1_048_576);
    }

    public static EffectiveInput.Term term(String id, String source, String target) {
        return new EffectiveInput.Term(id, source, target);
    }

    public static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }
}
