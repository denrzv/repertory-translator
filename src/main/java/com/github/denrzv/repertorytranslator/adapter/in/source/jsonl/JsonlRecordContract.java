package com.github.denrzv.repertorytranslator.adapter.in.source.jsonl;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;

/** The explicit field table of a JSONL record: name, whether it is required, and the allowed JSON types. */
final class JsonlRecordContract {

    /** JSON value types a field may have. */
    enum JsonType {
        STRING,
        INTEGER,
        OBJECT,
        NULL;

        static JsonType of(JsonNode node) {
            if (node.isString()) {
                return STRING;
            }
            if (node.isIntegralNumber() && node.canConvertToLong()) {
                return INTEGER;
            }
            if (node.isObject()) {
                return OBJECT;
            }
            return node.isNull() ? NULL : null;
        }
    }

    record Rule(boolean required, Set<JsonType> types) {
    }

    static final String DATASET_ID = "datasetId";
    static final String ROW_KEY = "rowKey";
    static final String RUBRIC_ID = "rubricId";
    static final String STRUCTURE = "structure";
    static final String SOURCE_LANGUAGE = "sourceLanguage";
    static final String SOURCE_TEXT = "sourceText";
    static final String PARENT_ID = "parentId";
    static final String ORDINAL = "ordinal";
    static final String LEVEL = "level";
    static final String CHAPTER_ID = "chapterId";
    static final String TEXT_RU = "textRu";
    static final String COMMENT_RU = "commentRu";
    static final String TEXT_RU_SOURCE = "textRuSource";
    static final String METADATA = "metadata";

    /** The field table in name order. */
    static final Map<String, Rule> FIELDS;

    static {
        Map<String, Rule> fields = new TreeMap<>();
        Set<JsonType> string = EnumSet.of(JsonType.STRING);
        Set<JsonType> id = EnumSet.of(JsonType.STRING, JsonType.INTEGER);
        Set<JsonType> optionalId = EnumSet.of(JsonType.STRING, JsonType.INTEGER, JsonType.NULL);
        Set<JsonType> optionalString = EnumSet.of(JsonType.STRING, JsonType.NULL);
        Set<JsonType> optionalInteger = EnumSet.of(JsonType.INTEGER, JsonType.NULL);
        for (String name : List.of(DATASET_ID, ROW_KEY, STRUCTURE, SOURCE_LANGUAGE, SOURCE_TEXT)) {
            fields.put(name, new Rule(true, string));
        }
        fields.put(RUBRIC_ID, new Rule(true, id));
        fields.put(PARENT_ID, new Rule(false, optionalId));
        fields.put(CHAPTER_ID, new Rule(false, optionalId));
        fields.put(ORDINAL, new Rule(false, optionalInteger));
        fields.put(LEVEL, new Rule(false, optionalInteger));
        for (String name : List.of(TEXT_RU, COMMENT_RU, TEXT_RU_SOURCE)) {
            fields.put(name, new Rule(false, optionalString));
        }
        fields.put(METADATA, new Rule(false, EnumSet.of(JsonType.OBJECT, JsonType.NULL)));
        FIELDS = java.util.Collections.unmodifiableMap(fields);
    }

    private JsonlRecordContract() {
    }

    /** The schema fingerprint: the {@code canon-v1} digest of the field table. */
    static String fingerprint() {
        CanonicalEncoder encoder = CanonicalEncoder.sha256().text("jsonl-record-v1").list(FIELDS.size());
        FIELDS.forEach((name, rule) -> {
            encoder.list(3).text(name).integer(rule.required() ? 1L : 0L).list(rule.types().size());
            rule.types().forEach(type -> encoder.text(type.name()));
        });
        return encoder.hexDigest();
    }
}
