package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Builds JSON documents with an explicit property order; every document ends with a single newline. */
final class Json {

    static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Json() {
    }

    static ObjectNode object() {
        return MAPPER.createObjectNode();
    }

    static String write(ObjectNode document) {
        return MAPPER.writeValueAsString(document) + System.lineSeparator();
    }

    /** The snapshot metadata section shared by import and coverage output. */
    static ObjectNode snapshot(SnapshotInfo info) {
        ObjectNode node = object();
        node.put("reference", info.ref().toString());
        node.put("dataset", info.ref().dataset().value());
        node.put("adapter", info.ref().adapterId());
        node.put("adapterVersion", info.ref().adapterVersion());
        node.put("inputSha256", info.input().sha256());
        node.put("inputSize", info.input().size());
        node.put("inputFileName", info.input().fileName());
        node.put("structureKind", info.source().structureKind().name());
        node.put("sourceLanguage", info.source().sourceLanguage());
        node.put("schemaFingerprint", info.source().schemaFingerprint());
        node.put("contentDigest", info.source().contentDigest());
        node.put("contentDigestVersion", info.source().contentDigestVersion());
        node.put("edition", info.registration().edition());
        node.put("licenseEvidence", info.registration().licenseEvidence());
        node.put("importedAt", info.importedAt());
        node.put("rows", info.counts().rubrics());
        node.set("rights", rights(info.registration().rights()));
        return node;
    }

    private static ObjectNode rights(Rights rights) {
        ObjectNode node = object();
        for (Rights.Kind kind : Rights.Kind.values()) {
            ObjectNode decision = node.putObject(camelCase(kind.optionName()));
            decision.put("decision", rights.decision(kind).name());
            decision.put("permitted", rights.decision(kind).permitted());
        }
        return node;
    }

    static ObjectNode counts(Map<String, Long> counts) {
        ObjectNode node = object();
        new TreeMap<>(counts).forEach(node::put);
        return node;
    }

    static String camelCase(String optionName) {
        StringBuilder text = new StringBuilder();
        boolean upper = false;
        for (char c : optionName.toCharArray()) {
            if (c == '-') {
                upper = true;
            } else {
                text.append(upper ? Character.toUpperCase(c) : Character.toLowerCase(c));
                upper = false;
            }
        }
        return text.toString();
    }

    /** {@code EXTERNAL_PROCESSING} → {@code external processing}. */
    static String words(String constant) {
        return constant.toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
