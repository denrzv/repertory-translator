package com.github.denrzv.repertorytranslator.adapter.in.source.jsonl;

import static com.github.denrzv.repertorytranslator.adapter.in.source.jsonl.JsonlLineParser.at;

import com.github.denrzv.repertorytranslator.adapter.in.source.StrictText;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.SourceDescription;
import com.github.denrzv.repertorytranslator.application.importing.SourceReader;
import com.github.denrzv.repertorytranslator.application.importing.SourceSink;
import com.github.denrzv.repertorytranslator.application.importing.TemporaryFiles;
import com.github.denrzv.repertorytranslator.domain.coverage.Scope;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Field;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.domain.source.RubricHierarchy;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import com.github.denrzv.repertorytranslator.domain.source.SuppliedLocalization;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Reads the strict synthetic JSONL contract (design D6). It splits lines itself so that it controls line
 * numbers, hashes every consumed byte, decodes strictly and validates every line, including other datasets'.
 */
public final class JsonlSourceReader implements SourceReader {

    public static final String ADAPTER_ID = "jsonl";
    static final int ADAPTER_VERSION = 1;

    @Override
    public String adapterId() {
        return ADAPTER_ID;
    }

    @Override
    public int adapterVersion() {
        return ADAPTER_VERSION;
    }

    @Override
    public void checkSourceStable(Path input) {
        // A JSONL file has no sidecar files; the fingerprint checks cover it.
    }

    @Override
    public SourceDescription read(Path input, DatasetId dataset, TemporaryFiles temporaryFiles, SourceSink sink) {
        MessageDigest digest = CanonicalEncoder.newSha256();
        Selection selection = new Selection(dataset, sink);
        try (InputStream in = new BufferedInputStream(new DigestInputStream(
                Files.newInputStream(input, StandardOpenOption.READ), digest))) {
            readLines(in, selection);
        } catch (IOException e) {
            throw new InputRejected("the input file cannot be read", e);
        }
        if (selection.structure == null) {
            throw new InputRejected("the input has no records for dataset " + dataset);
        }
        return new SourceDescription(selection.structure, selection.language, JsonlRecordContract.fingerprint(),
                CanonicalEncoder.hex(digest.digest()), selection.foreignIds, selection.otherRecords);
    }

    private static void readLines(InputStream in, Selection selection) throws IOException {
        JsonlLineParser parser = new JsonlLineParser();
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        long number = 1;
        for (int b = in.read(); b >= 0; b = in.read()) {
            if (b == '\n') {
                selection.accept(parser, line.toByteArray(), number++);
                line.reset();
            } else {
                line.write(b);
            }
        }
        if (line.size() > 0) {
            selection.accept(parser, line.toByteArray(), number);
        }
    }

    /** Routes validated records: the selected dataset to the sink, others to the foreign-ID set. */
    private static final class Selection {

        private final DatasetId dataset;
        private final SourceSink sink;
        private final Set<NativeId> foreignIds = new HashSet<>();
        private StructureKind structure;
        private String language;
        private long otherRecords;

        Selection(DatasetId dataset, SourceSink sink) {
            this.dataset = dataset;
            this.sink = sink;
        }

        void accept(JsonlLineParser parser, byte[] bytes, long line) {
            int length = bytes.length > 0 && bytes[bytes.length - 1] == '\r' ? bytes.length - 1 : bytes.length;
            if (line == 1 && length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                    && (bytes[2] & 0xFF) == 0xBF) {
                throw new InputRejected(at(line) + "invalid encoding: byte order mark");
            }
            String text = StrictText.decodeOrNull(bytes, 0, length);
            if (text == null) {
                throw new InputRejected(at(line) + "invalid encoding: not valid UTF-8");
            }
            if (text.isEmpty()) {
                throw new InputRejected(at(line) + "not a JSON object");
            }
            JsonNode node = parser.parse(text, line);
            // Record-level rules apply to every line, whichever dataset it belongs to.
            StructureKind kind = structure(node, line);
            if (kind == StructureKind.FLAT_PATH) {
                requireAbsent(node, JsonlRecordContract.PARENT_ID, line);
                requireAbsent(node, JsonlRecordContract.LEVEL, line);
            }
            if (!dataset.value().equals(node.get(JsonlRecordContract.DATASET_ID).stringValue())) {
                otherRecords++;
                foreignIds.add(new NativeId(typed(node.get(JsonlRecordContract.RUBRIC_ID))));
                return;
            }
            // Consistency across records applies within the selected dataset only.
            checkConsistent(kind, node.get(JsonlRecordContract.SOURCE_LANGUAGE).stringValue(), line);
            sink.rubric(rubric(parser, node, line));
        }

        private void checkConsistent(StructureKind kind, String sourceLanguage, long line) {
            if (structure == null) {
                structure = kind;
                language = sourceLanguage;
                return;
            }
            if (structure != kind) {
                throw new InputRejected(at(line) + "the dataset mixes structure kinds");
            }
            if (!language.equals(sourceLanguage)) {
                throw new InputRejected(at(line) + "the dataset mixes source languages");
            }
        }

        private static StructureKind structure(JsonNode node, long line) {
            String value = node.get(JsonlRecordContract.STRUCTURE).stringValue();
            for (StructureKind kind : StructureKind.values()) {
                if (kind.name().equals(value)) {
                    return kind;
                }
            }
            throw new InputRejected(at(line) + "field " + JsonlRecordContract.STRUCTURE
                    + " must be EXPLICIT_PARENT or FLAT_PATH");
        }

        private static void requireAbsent(JsonNode node, String field, long line) {
            JsonNode value = node.get(field);
            if (value != null && !value.isNull()) {
                throw new InputRejected(at(line) + "field " + field + " must be null or absent in a FLAT_PATH dataset");
            }
        }
    }

    private static SourceRubric rubric(JsonlLineParser parser, JsonNode node, long line) {
        List<Field> fields = new ArrayList<>(JsonlRecordContract.FIELDS.size());
        for (String name : JsonlRecordContract.FIELDS.keySet()) {
            JsonNode value = node.get(name);
            if (JsonlRecordContract.METADATA.equals(name) && value != null && value.isObject()) {
                fields.add(new Field(name, TypedValue.ofText(parser.mapper().writeValueAsString(value))));
            } else {
                fields.add(new Field(name, typed(value)));
            }
        }
        RubricHierarchy hierarchy = new RubricHierarchy(new NativeId(typed(node.get(JsonlRecordContract.RUBRIC_ID))),
                NativeId.ofNullable(typed(node.get(JsonlRecordContract.PARENT_ID))),
                typed(node.get(JsonlRecordContract.CHAPTER_ID)),
                typed(node.get(JsonlRecordContract.LEVEL)).longOrNull(),
                typed(node.get(JsonlRecordContract.ORDINAL)).longOrNull());
        SuppliedLocalization supplied = new SuppliedLocalization(text(node, JsonlRecordContract.TEXT_RU),
                text(node, JsonlRecordContract.COMMENT_RU), text(node, JsonlRecordContract.TEXT_RU_SOURCE));
        return new SourceRubric(new RowKey(node.get(JsonlRecordContract.ROW_KEY).stringValue()), line, hierarchy,
                node.get(JsonlRecordContract.SOURCE_TEXT).stringValue(), supplied, Scope.ALL, fields);
    }

    private static String text(JsonNode node, String field) {
        return typed(node.get(field)).textOrNull();
    }

    private static TypedValue typed(JsonNode value) {
        if (value == null || value.isNull()) {
            return TypedValue.NULL;
        }
        if (value.isIntegralNumber()) {
            return TypedValue.of(value.longValue());
        }
        return TypedValue.ofText(value.stringValue());
    }
}
