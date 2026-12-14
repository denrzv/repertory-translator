package com.github.denrzv.repertorytranslator.domain.provider;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The {@code openai} section (design D8). The model and {@code maxOutputTokens} are required and no model is
 * built in. The service tier is {@code default}, the only tier M4 sends. Optional settings are sent only when
 * configured.
 */
public record OpenAiSettings(String model, long maxOutputTokens, int maxItemsPerRequest, int maxRequestBytes,
        Long requestOverheadTokens, String reasoningEffort, BigDecimal temperature, String serviceTier,
        int connectTimeoutSeconds, int requestTimeoutSeconds, int totalDeadlineSeconds, long responseCapBytes)
        implements ProviderSettings {

    public static final String HOST = "api.openai.com";
    public static final String DEFAULT_TIER = "default";
    /** Well below the 5,000-property limit of structured-output schemas. */
    public static final int MAX_ITEMS = 500;
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    public static final int MIN_OUTPUT_TOKENS = 16;
    private static final BigDecimal MAX_TEMPERATURE = BigDecimal.valueOf(2);

    public OpenAiSettings {
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("openai.model is missing: no default model is chosen");
        }
        ProviderSettings.range(maxOutputTokens, MIN_OUTPUT_TOKENS, 1_000_000, "openai.maxOutputTokens");
        ProviderSettings.range(maxItemsPerRequest, 1, MAX_ITEMS, "openai.maxItemsPerRequest");
        ProviderSettings.range(maxRequestBytes, 1, MAX_BYTES, "openai.maxRequestBytes");
        if (requestOverheadTokens != null) {
            ProviderSettings.range(requestOverheadTokens, 0, Long.MAX_VALUE, "openai.requestOverheadTokens");
        }
        if (reasoningEffort != null && reasoningEffort.isBlank()) {
            throw new IllegalArgumentException("openai.reasoningEffort must not be blank");
        }
        if (temperature != null && (temperature.signum() < 0 || temperature.compareTo(MAX_TEMPERATURE) > 0)) {
            throw new IllegalArgumentException("openai.temperature must be between 0 and 2");
        }
        serviceTier = serviceTier == null ? DEFAULT_TIER : serviceTier;
        if (!DEFAULT_TIER.equals(serviceTier)) {
            throw new IllegalArgumentException("openai.serviceTier: M4 supports only the default service tier");
        }
        Timeouts.check("openai", connectTimeoutSeconds, requestTimeoutSeconds, totalDeadlineSeconds);
        ProviderSettings.range(responseCapBytes, 1, MAX_RESPONSE_CAP, "openai.responseCapBytes");
    }

    @Override
    public ProviderName provider() {
        return ProviderName.OPENAI;
    }

    @Override
    public String officialHost() {
        return HOST;
    }

    @Override
    public Map<String, String> canonicalFields() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("model", model);
        fields.put("maxOutputTokens", Long.toString(maxOutputTokens));
        fields.put("maxItemsPerRequest", Integer.toString(maxItemsPerRequest));
        fields.put("maxRequestBytes", Integer.toString(maxRequestBytes));
        fields.put("requestOverheadTokens", requestOverheadTokens == null ? null : requestOverheadTokens.toString());
        fields.put("reasoningEffort", reasoningEffort);
        fields.put("temperature", temperature == null ? null : temperature.toPlainString());
        fields.put("serviceTier", serviceTier);
        Timeouts.put(fields, connectTimeoutSeconds, requestTimeoutSeconds, totalDeadlineSeconds, responseCapBytes);
        return Collections.unmodifiableMap(fields);
    }
}
