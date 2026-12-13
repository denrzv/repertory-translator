package com.github.denrzv.repertorytranslator.adapter.out.bundle;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/**
 * A JSON object with exactly the expected fields and strictly typed accessors. Messages name the line and the
 * field, never the input text.
 */
final class StrictObject {

    private final JsonNode node;
    private final long line;

    StrictObject(JsonNode node, long line, Set<String> fields) {
        this.node = node;
        this.line = line;
        if (node == null || !node.isObject()) {
            throw invalid("is not a JSON object");
        }
        for (Map.Entry<String, JsonNode> property : node.properties()) {
            if (!fields.contains(property.getKey())) {
                throw invalid("has an unknown field");
            }
        }
        for (String field : fields) {
            if (!node.has(field)) {
                throw invalid("lacks the field " + field);
            }
        }
    }

    InputRejected invalid(String problem) {
        return new InputRejected("bundle line " + line + " " + problem);
    }

    String string(String field) {
        JsonNode value = node.get(field);
        if (!value.isString() || hasUnpairedSurrogate(value.stringValue())) {
            throw invalid("has a field " + field + " that is not a string");
        }
        return value.stringValue();
    }

    String nullableString(String field) {
        return node.get(field).isNull() ? null : string(field);
    }

    long integer(String field) {
        JsonNode value = node.get(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw invalid("has a field " + field + " that is not an integer");
        }
        return value.longValue();
    }

    TypedValue typed(String field) {
        JsonNode value = node.get(field);
        if (value.isNull()) {
            return TypedValue.NULL;
        }
        return value.isString() ? TypedValue.ofText(string(field)) : TypedValue.of(integer(field));
    }

    <T> T parsed(String field, Function<String, T> parser) {
        String text = string(field);
        try {
            return parser.apply(text);
        } catch (IllegalArgumentException e) {
            throw invalid("has an invalid " + field);
        }
    }

    <E extends Enum<E>> E enumValue(String field, Class<E> type) {
        E value = enumNamed(string(field), type);
        if (value == null) {
            throw invalid("has an unknown " + field);
        }
        return value;
    }

    List<String> strings(String field) {
        JsonNode array = node.get(field);
        if (!array.isArray()) {
            throw invalid("has a field " + field + " that is not an array");
        }
        List<String> values = new ArrayList<>();
        for (JsonNode element : array) {
            if (!element.isString() || hasUnpairedSurrogate(element.stringValue())) {
                throw invalid("has a field " + field + " with a non-string element");
            }
            values.add(element.stringValue());
        }
        return values;
    }

    StrictObject object(String field, Set<String> fields) {
        return new StrictObject(node.get(field), line, fields);
    }

    List<StrictObject> objects(String field, Set<String> fields) {
        JsonNode array = node.get(field);
        if (!array.isArray()) {
            throw invalid("has a field " + field + " that is not an array");
        }
        List<StrictObject> objects = new ArrayList<>();
        for (JsonNode element : array) {
            objects.add(new StrictObject(element, line, fields));
        }
        return objects;
    }

    static <E extends Enum<E>> E enumNamed(String name, Class<E> type) {
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(name)) {
                return constant;
            }
        }
        return null;
    }

    private static boolean hasUnpairedSurrogate(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(c)) {
                return true;
            }
        }
        return false;
    }
}
