package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The {@code deepl} section (design D8). The plan selects the official host; there is no base URL. The model type
 * is required. Limits stay within DeepL's caps of 50 texts and 128 KiB.
 */
public record DeepLSettings(Plan plan, String modelType, int maxTextsPerRequest, int maxRequestBytes,
        boolean glossaries, int maxGlossaryCandidates, int connectTimeoutSeconds, int requestTimeoutSeconds,
        int totalDeadlineSeconds, long responseCapBytes, boolean flatPathContext) implements ProviderSettings {

    public static final int MAX_TEXTS = 50;
    public static final int MAX_BYTES = 128 * 1024;
    public static final String PRO_HOST = "api.deepl.com";
    public static final String FREE_HOST = "api-free.deepl.com";
    public static final String FLAT_PATH_CONTEXT = "flatPathContext";
    public static final Set<String> MODEL_TYPES = Set.of("quality_optimized", "prefer_quality_optimized");

    /** The DeepL API plan, which selects the host. */
    public enum Plan {
        PRO,
        FREE
    }

    /** Settings without the opt-in flat-path chapter context. */
    public DeepLSettings(Plan plan, String modelType, int maxTextsPerRequest, int maxRequestBytes,
            boolean glossaries, int maxGlossaryCandidates, int connectTimeoutSeconds, int requestTimeoutSeconds,
            int totalDeadlineSeconds, long responseCapBytes) {
        this(plan, modelType, maxTextsPerRequest, maxRequestBytes, glossaries, maxGlossaryCandidates,
                connectTimeoutSeconds, requestTimeoutSeconds, totalDeadlineSeconds, responseCapBytes, false);
    }

    public DeepLSettings {
        Objects.requireNonNull(plan, "deepl.plan is missing: expected PRO or FREE");
        if (modelType == null) {
            throw new IllegalArgumentException("deepl.modelType is missing: expected quality_optimized or"
                    + " prefer_quality_optimized");
        }
        if (!MODEL_TYPES.contains(modelType)) {
            throw new IllegalArgumentException("deepl.modelType must be quality_optimized or prefer_quality_optimized");
        }
        ProviderSettings.range(maxTextsPerRequest, 1, MAX_TEXTS, "deepl.maxTextsPerRequest");
        ProviderSettings.range(maxRequestBytes, 1, MAX_BYTES, "deepl.maxRequestBytes");
        ProviderSettings.range(maxGlossaryCandidates, 1, 10, "deepl.maxGlossaryCandidates");
        Timeouts.check("deepl", connectTimeoutSeconds, requestTimeoutSeconds, totalDeadlineSeconds);
        ProviderSettings.range(responseCapBytes, 1, MAX_RESPONSE_CAP, "deepl.responseCapBytes");
    }

    @Override
    public ProviderName provider() {
        return ProviderName.DEEPL;
    }

    @Override
    public String officialHost() {
        return plan == Plan.PRO ? PRO_HOST : FREE_HOST;
    }

    @Override
    public int maxItemsPerRequest() {
        return maxTextsPerRequest;
    }

    @Override
    public Map<String, String> canonicalFields() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("plan", plan.name());
        fields.put("modelType", modelType);
        fields.put("maxTextsPerRequest", Integer.toString(maxTextsPerRequest));
        fields.put("maxRequestBytes", Integer.toString(maxRequestBytes));
        fields.put("glossaries", Boolean.toString(glossaries));
        fields.put("maxGlossaryCandidates", Integer.toString(maxGlossaryCandidates));
        Timeouts.put(fields, connectTimeoutSeconds, requestTimeoutSeconds, totalDeadlineSeconds, responseCapBytes);
        if (flatPathContext) {
            fields.put(FLAT_PATH_CONTEXT, Boolean.toString(flatPathContext));
        }
        return Collections.unmodifiableMap(fields);
    }
}
