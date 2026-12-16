package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.domain.source.Field;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Encodes verbatim records as compact JSON objects with fields in name order: INTEGER as a JSON integer, TEXT
 * as a JSON string and NULL as null. Decoding restores the same typed values, so the stored JSON is a lossless
 * record of the source values.
 */
final class JsonCodec {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private JsonCodec() {
    }

    static String fields(List<Field> fields) {
        ObjectNode object = MAPPER.createObjectNode();
        fields.stream().sorted(Comparator.comparing(Field::name)).forEach(field -> {
            switch (field.value()) {
                case TypedValue.Null ignored -> object.putNull(field.name());
                case TypedValue.Int(long number) -> object.put(field.name(), number);
                case TypedValue.Text(String text) -> object.put(field.name(), text);
            }
        });
        return MAPPER.writeValueAsString(object);
    }

    static List<Field> parseFields(String json) {
        JsonNode object = MAPPER.readTree(json);
        List<Field> fields = new ArrayList<>(object.size());
        for (Map.Entry<String, JsonNode> entry : object.properties()) {
            fields.add(new Field(entry.getKey(), typed(entry.getValue())));
        }
        return fields;
    }

    static String strings(List<String> values) {
        ArrayNode array = MAPPER.createArrayNode();
        values.forEach(array::add);
        return MAPPER.writeValueAsString(array);
    }

    static List<String> parseStrings(String json) {
        List<String> values = new ArrayList<>();
        MAPPER.readTree(json).forEach(node -> values.add(node.stringValue()));
        return values;
    }

    /** Reads an optional nullable string field of a stored JSON object; absent, null or non-string gives null. */
    static String optionalString(String json, String field) {
        JsonNode value = MAPPER.readTree(json).get(field);
        return value != null && value.isString() ? value.stringValue() : null;
    }

    /** Whether a stored JSON object carries the given field, even when its value is null. */
    static boolean hasField(String json, String field) {
        return MAPPER.readTree(json).has(field);
    }

    /** Encodes string pairs as a JSON object in the map's iteration order. */
    static String stringMap(Map<String, String> values) {
        ObjectNode object = MAPPER.createObjectNode();
        values.forEach(object::put);
        return MAPPER.writeValueAsString(object);
    }

    static Map<String, String> parseStringMap(String json) {
        Map<String, String> values = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : MAPPER.readTree(json).properties()) {
            values.put(entry.getKey(), entry.getValue().stringValue());
        }
        return values;
    }

    /** Encodes counts as a JSON object in the map's iteration order. */
    static String counts(Map<String, Long> values) {
        ObjectNode object = MAPPER.createObjectNode();
        values.forEach(object::put);
        return MAPPER.writeValueAsString(object);
    }

    private static TypedValue typed(JsonNode node) {
        if (node.isNull()) {
            return TypedValue.NULL;
        }
        if (node.isIntegralNumber() && node.canConvertToLong()) {
            return TypedValue.of(node.longValue());
        }
        if (node.isString()) {
            return TypedValue.ofText(node.stringValue());
        }
        throw new IllegalStateException("unexpected stored JSON value type " + node.getNodeType());
    }
}
