package com.github.denrzv.repertorytranslator.adapter.out.openai;

import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Validates a {@code 200} Responses body (design D5): status {@code completed}, reasoning items ignored, exactly one
 * message with one {@code output_text}, the text parsed strictly as one JSON object without duplicate keys, the
 * exact key set and non-empty values. Reported usage is kept on every invalid output.
 */
final class OpenAiResponses {

    static final String SERVICE_TIER_MISMATCH = "SERVICE_TIER_MISMATCH";
    private static final String TYPE = "type";
    private static final String MESSAGE = "message";
    private static final String REASONING = "reasoning";
    private static final String USAGE = "usage";

    private final JsonMapper strict = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    ProviderOutcome validate(ProviderOutcome.Meta meta, ProviderRequest request, byte[] body, String requestId) {
        JsonNode root;
        try {
            root = strict.readTree(body);
        } catch (JacksonException e) {
            return invalid(meta, OutcomeReason.MALFORMED_RESPONSE, ProviderUsage.ids(null, requestId));
        }
        ProviderUsage usage = usage(root, requestId);
        String status = root.path("status").asString("");
        if ("incomplete".equals(status)) {
            return invalid(meta, OutcomeReason.INCOMPLETE, usage);
        }
        if (!"completed".equals(status)) {
            return invalid(meta, OutcomeReason.MALFORMED_RESPONSE, usage);
        }
        List<JsonNode> messages = new ArrayList<>();
        for (JsonNode item : root.path("output")) {
            String type = item.path(TYPE).asString("");
            if (MESSAGE.equals(type)) {
                messages.add(item);
            } else if (!REASONING.equals(type)) {
                return invalid(meta, OutcomeReason.MALFORMED_RESPONSE, usage);
            }
        }
        if (messages.size() != 1 || messages.getFirst().path("content").size() != 1) {
            return invalid(meta, OutcomeReason.MALFORMED_RESPONSE, usage);
        }
        return content(meta, request, messages.getFirst().path("content").get(0), usage);
    }

    private ProviderOutcome content(ProviderOutcome.Meta meta, ProviderRequest request, JsonNode content,
            ProviderUsage usage) {
        String type = content.path(TYPE).asString("");
        if ("refusal".equals(type)) {
            return invalid(meta, OutcomeReason.REFUSAL, usage);
        }
        JsonNode text = content.get("text");
        if (!"output_text".equals(type) || text == null || !text.isString()) {
            return invalid(meta, OutcomeReason.MALFORMED_RESPONSE, usage);
        }
        JsonNode translations;
        try {
            translations = strict.readTree(text.stringValue());
        } catch (JacksonException e) {
            return invalid(meta, OutcomeReason.MALFORMED_JSON, usage);
        }
        if (translations == null || !translations.isObject()) {
            return invalid(meta, OutcomeReason.MALFORMED_JSON, usage);
        }
        Map<String, String> byKey = new LinkedHashMap<>();
        translations.properties().forEach(e -> byKey.put(e.getKey(), e.getValue().isString()
                ? e.getValue().stringValue() : ""));
        return ProviderOutcome.keyed(meta, request, byKey, usage, List.of());
    }

    private static ProviderUsage usage(JsonNode root, String requestId) {
        JsonNode usage = root.path(USAGE);
        List<String> discrepancies = new ArrayList<>();
        String tier = text(root.get("service_tier"));
        if (tier != null && !OpenAiSettings.DEFAULT_TIER.equals(tier)) {
            discrepancies.add(SERVICE_TIER_MISMATCH);
        }
        return new ProviderUsage(null, count(usage.get("input_tokens")),
                count(usage.path("input_tokens_details").get("cached_tokens")), count(usage.get("output_tokens")),
                count(usage.path("output_tokens_details").get("reasoning_tokens")), text(root.get("id")), requestId,
                text(root.get("model")), tier, discrepancies);
    }

    private static Long count(JsonNode node) {
        return node != null && node.canConvertToLong() && node.asLong() >= 0 ? node.asLong() : null;
    }

    private static String text(JsonNode node) {
        return node != null && node.isString() ? node.stringValue() : null;
    }

    private static ProviderOutcome.Failed invalid(ProviderOutcome.Meta meta, String reason, ProviderUsage usage) {
        return new ProviderOutcome.Failed(meta, FailureKind.INVALID_OUTPUT, reason, null, usage);
    }
}
