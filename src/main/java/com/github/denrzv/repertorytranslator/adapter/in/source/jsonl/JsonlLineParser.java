package com.github.denrzv.repertorytranslator.adapter.in.source.jsonl;

import com.github.denrzv.repertorytranslator.adapter.in.source.StrictText;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Parses and validates one JSONL line against the record contract. Messages name the line and field only;
 * Jackson's own messages are never echoed, because they may quote input text.
 */
final class JsonlLineParser {

    private static final Pattern DUPLICATE = Pattern.compile("Duplicate (?:Object )?(?:property|field) \"([^\"]*)\"");

    /**
     * Floating-point numbers are read as {@code BigDecimal} with their scale kept, so {@code metadata} is stored
     * with exactly the values supplied: no rounding to {@code double}, no overflow to infinity or underflow to
     * zero, and no stripped trailing zeros.
     */
    private final ObjectMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    ObjectMapper mapper() {
        return mapper;
    }

    /** Parses one decoded line into a validated JSON object. */
    JsonNode parse(String text, long line) {
        JsonNode node;
        try {
            node = mapper.readTree(text);
        } catch (JacksonException e) {
            throw new InputRejected(at(line) + describe(e));
        }
        if (node == null || !node.isObject()) {
            throw new InputRejected(at(line) + "not a JSON object");
        }
        if (containsUnpairedSurrogate(node)) {
            throw new InputRejected(at(line) + "invalid encoding: a string contains an unpaired surrogate");
        }
        validateFields(node, line);
        return node;
    }

    static String at(long line) {
        return "line " + line + ": ";
    }

    private static String describe(JacksonException e) {
        Matcher matcher = DUPLICATE.matcher(String.valueOf(e.getOriginalMessage()));
        if (matcher.find()) {
            String name = matcher.group(1);
            return "duplicate key " + (JsonlRecordContract.FIELDS.containsKey(name) ? name : "in an object");
        }
        return "not a valid JSON object";
    }

    private static void validateFields(JsonNode node, long line) {
        for (Map.Entry<String, JsonNode> property : node.properties()) {
            JsonlRecordContract.Rule rule = JsonlRecordContract.FIELDS.get(property.getKey());
            if (rule == null) {
                throw new InputRejected(at(line) + "unknown field " + property.getKey());
            }
            JsonlRecordContract.JsonType type = JsonlRecordContract.JsonType.of(property.getValue());
            if (type == null || !rule.types().contains(type)) {
                throw new InputRejected(at(line) + "field " + property.getKey() + " has a wrong value type");
            }
        }
        for (Map.Entry<String, JsonlRecordContract.Rule> field : JsonlRecordContract.FIELDS.entrySet()) {
            if (field.getValue().required() && !node.has(field.getKey())) {
                throw new InputRejected(at(line) + "missing required field " + field.getKey());
            }
        }
    }

    private static boolean containsUnpairedSurrogate(JsonNode node) {
        if (node.isString()) {
            return StrictText.hasUnpairedSurrogate(node.stringValue());
        }
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> property : node.properties()) {
                if (StrictText.hasUnpairedSurrogate(property.getKey()) || containsUnpairedSurrogate(property.getValue())) {
                    return true;
                }
            }
        }
        if (node.isArray()) {
            for (JsonNode element : node) {
                if (containsUnpairedSurrogate(element)) {
                    return true;
                }
            }
        }
        return false;
    }
}
