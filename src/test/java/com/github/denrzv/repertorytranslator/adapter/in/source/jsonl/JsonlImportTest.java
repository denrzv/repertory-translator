package com.github.denrzv.repertorytranslator.adapter.in.source.jsonl;

import static com.github.denrzv.repertorytranslator.support.TestImports.importFile;
import static com.github.denrzv.repertorytranslator.support.TestImports.rows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class JsonlImportTest {

    static final Path FIXTURES = Path.of("src/test/resources/fixtures/jsonl");
    static final Path EXAMPLE = Path.of("examples/rubrics.jsonl");
    private static final String JSONL = "jsonl";
    private static final String DEMO = "demo";
    private static final String VALID = "{\"datasetId\": \"demo\", \"rowKey\": \"a\", \"rubricId\": \"0\","
            + " \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\", \"sourceText\": \"Day\"}";

    @TempDir
    Path dir;

    private Path workspace() {
        return dir.resolve("ws");
    }

    private ImportResult importFixture(String name, String dataset) {
        return importFile(JSONL, dataset, FIXTURES.resolve(name), workspace());
    }

    @Test
    void exampleFileImportsSyntheticTree() throws SQLException {
        ImportResult result = importFile(JSONL, "synthetic-tree", EXAMPLE, workspace());

        assertThat(result.status()).isEqualTo(ImportResult.Status.IMPORTED);
        assertThat(result.snapshot().counts().rubrics()).isEqualTo(3);
        assertThat(result.snapshot().counts().otherDatasetRecords()).isEqualTo(6);
        assertThat(rows(workspace(), "SELECT r.row_key, r.supplied_ru, p.kind, p.depth, p.ancestors_json"
                + " FROM source_rubric r JOIN rubric_path p USING (snapshot_id, row_key) ORDER BY r.source_position"))
                .containsExactly("a|День|RESOLVED|0|[]", "b|null|RESOLVED|1|[\"a\"]", "c|Дождь|RESOLVED|2|[\"a\",\"b\"]");
    }

    @Test
    void datasetAbsentFromFileIsRejected() {
        assertThatThrownBy(() -> importFile(JSONL, "missing", EXAMPLE, workspace()))
                .isInstanceOf(InputRejected.class).hasMessage("the input has no records for dataset missing");
    }

    @Test
    void flatPathIsNotSplit() throws SQLException {
        ImportResult result = importFile(JSONL, "synthetic-flat", EXAMPLE, workspace());

        assertThat(result.snapshot().source().structureKind()).isEqualTo(StructureKind.FLAT_PATH);
        assertThat(rows(workspace(), "SELECT r.source_text, p.kind FROM source_rubric r JOIN rubric_path p"
                + " USING (snapshot_id, row_key)")).containsExactly("Tag, Wetter (Wind, Regen)|FLAT");
    }

    @Test
    void suppliedValuesMetadataAndTextArePreservedVerbatim() throws SQLException {
        importFixture("tree.jsonl", DEMO);

        assertThat(rows(workspace(), "SELECT supplied_ru, supplied_comment_ru, supplied_ru_source FROM source_rubric"
                + " WHERE row_key = 'c'")).containsExactly("Дождь|synthetic comment|test parent+text");
        assertThat(rows(workspace(), "SELECT source_text, supplied_ru FROM source_rubric WHERE row_key = 'd'"))
                .containsExactly(" Café  |   ");
        String raw = rows(workspace(), "SELECT raw_json FROM source_rubric WHERE row_key = 'a'").getFirst();
        String metadata = JsonMapper.builder().build().readTree(raw).get("metadata").stringValue();
        var mapper = JsonMapper.builder().build();
        assertThat(mapper.readTree(metadata)).isEqualTo(mapper.readTree("{\"origin\": {\"page\": 12}, \"tags\": [\"a\", \"b\"]}"));
    }

    @Test
    void childrenBeforeParentsResolve() throws SQLException {
        importFixture("children-first.jsonl", DEMO);

        assertThat(rows(workspace(), "SELECT row_key, source_position, kind, depth FROM rubric_path"
                + " JOIN source_rubric USING (snapshot_id, row_key) ORDER BY source_position"))
                .containsExactly("c|1|RESOLVED|2", "b|2|RESOLVED|1", "a|3|RESOLVED|0");
    }

    @Test
    void parentOnlyInAnotherDatasetIsOutOfScope() throws SQLException {
        ImportResult result = importFixture("scope.jsonl", "a");

        assertThat(result.snapshot().counts().anomaliesByType()).isEqualTo(Map.of("PARENT_OUT_OF_SCOPE", 1L));
        assertThat(rows(workspace(), "SELECT kind, unresolved_reason, parent_row_key FROM rubric_path"))
                .containsExactly("UNRESOLVED|PARENT_OUT_OF_SCOPE|null");
    }

    @Test
    void anomaliesKeepEveryRowAndAreQuarantined() throws SQLException {
        ImportResult result = importFixture("anomalies.jsonl", DEMO);

        assertThat(result.snapshot().counts().rubrics()).isEqualTo(7);
        assertThat(result.snapshot().counts().anomaliesByType()).isEqualTo(Map.of("DUPLICATE_NATIVE_ID", 1L,
                "AMBIGUOUS_PARENT", 1L, "MISSING_PARENT", 1L, "LEVEL_MISMATCH", 1L));
        assertThat(result.snapshot().counts().quarantined().rows()).isEqualTo(6);
        assertThat(rows(workspace(), "SELECT row_keys_json FROM import_anomaly WHERE type = 'AMBIGUOUS_PARENT'"))
                .containsExactly("[\"c\",\"p1\",\"p2\"]");
        assertThat(rows(workspace(), "SELECT row_key, eligibility, quarantine_reasons_json FROM rubric_path"
                + " JOIN source_rubric USING (snapshot_id, row_key) ORDER BY source_position")).containsExactly(
                "p1|QUARANTINED|[\"DUPLICATE_NATIVE_ID\"]", "p2|QUARANTINED|[\"DUPLICATE_NATIVE_ID\"]",
                "c|QUARANTINED|[\"AMBIGUOUS_PARENT\"]", "g|QUARANTINED|[\"ANCESTOR_QUARANTINED\"]",
                "m|QUARANTINED|[\"MISSING_PARENT\"]", "root|ELIGIBLE|[]", "child|QUARANTINED|[\"LEVEL_MISMATCH\"]");
    }

    @ParameterizedTest
    @CsvSource({
        "error-missing-rowkey.jsonl, line 2: missing required field rowKey",
        "error-blank-line.jsonl, line 3: not a JSON object",
        "error-unknown-field.jsonl, line 1: unknown field parentKey",
        "error-duplicate-key.jsonl, line 1: duplicate key sourceText",
        "error-wrong-type.jsonl, line 1: field level has a wrong value type",
        "error-unpaired-surrogate.jsonl, line 1: invalid encoding: a string contains an unpaired surrogate",
        "error-mixed-structure.jsonl, line 2: the dataset mixes structure kinds",
        "error-flat-with-parent.jsonl, line 1: field parentId must be null or absent in a FLAT_PATH dataset",
        "error-duplicate-row-key.jsonl, duplicate row key b at source positions 1 and 3",
        "error-cycle.jsonl, 'cycle in parent links between row keys x, y'"
    })
    void hardErrorsNameTheRecordWithoutLabelText(String fixture, String message) throws IOException {
        assertThatThrownBy(() -> importFixture(fixture, DEMO)).isInstanceOf(InputRejected.class)
                .hasMessage(message.strip());
        assertNoSnapshot();
    }

    private void assertNoSnapshot() throws IOException {
        try {
            assertThat(rows(workspace(), "SELECT count(*) FROM dataset_snapshot")).containsExactly("0");
            assertThat(rows(workspace(), "SELECT count(*) FROM source_rubric")).containsExactly("0");
        } catch (SQLException e) {
            throw new IOException(e);
        }
    }

    @Test
    void byteOrderMarkIsRejected() throws IOException {
        Path file = dir.resolve("bom.jsonl");
        byte[] line = (VALID + "\n").getBytes(StandardCharsets.UTF_8);
        byte[] bytes = new byte[line.length + 3];
        bytes[0] = (byte) 0xEF;
        bytes[1] = (byte) 0xBB;
        bytes[2] = (byte) 0xBF;
        System.arraycopy(line, 0, bytes, 3, line.length);
        Files.write(file, bytes);

        assertThatThrownBy(() -> importFile(JSONL, DEMO, file, workspace())).isInstanceOf(InputRejected.class)
                .hasMessage("line 1: invalid encoding: byte order mark");
    }

    @Test
    void invalidUtf8NamesLineButNotLabel() throws IOException {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            text.append(VALID.replace("\"a\"", "\"k" + i + "\"").replace("\"0\"", "\"" + i + "\"")).append('\n');
        }
        byte[] head = text.toString().getBytes(StandardCharsets.UTF_8);
        byte[] bad = (VALID.replace("Day", "Stitching\u0001")).getBytes(StandardCharsets.UTF_8);
        int marker = new String(bad, StandardCharsets.UTF_8).indexOf('\u0001');
        bad[marker] = (byte) 0xC3;
        Path file = dir.resolve("bad.jsonl");
        byte[] all = new byte[head.length + bad.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(bad, 0, all, head.length, bad.length);
        Files.write(file, all);

        assertThatThrownBy(() -> importFile(JSONL, DEMO, file, workspace())).isInstanceOf(InputRejected.class)
                .hasMessage("line 7: invalid encoding: not valid UTF-8")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Stitching"));
    }

    @Test
    void crlfLineEndingsAreAccepted() throws IOException, SQLException {
        Path file = Files.writeString(dir.resolve("crlf.jsonl"), VALID + "\r\n", StandardCharsets.UTF_8);

        importFile(JSONL, DEMO, file, workspace());

        assertThat(rows(workspace(), "SELECT source_text FROM source_rubric")).containsExactly("Day");
    }

    @Test
    void trailingTokensAreRejected() throws IOException {
        Path file = Files.writeString(dir.resolve("trailing.jsonl"), VALID + " {}\n", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> importFile(JSONL, DEMO, file, workspace())).isInstanceOf(InputRejected.class)
                .hasMessage("line 1: not a valid JSON object");
    }

    @Test
    void siblingsKeepInputOrder() throws IOException, SQLException {
        String root = VALID.replace("\"a\"", "\"r\"").replace("\"0\"", "\"0\"");
        StringBuilder text = new StringBuilder(root).append('\n');
        for (String key : new String[] {"c", "a", "b"}) {
            text.append(VALID.replace("\"rowKey\": \"a\"", "\"rowKey\": \"" + key + "\"")
                    .replace("\"rubricId\": \"0\"", "\"rubricId\": \"" + key + "\", \"parentId\": \"0\"")).append('\n');
        }
        Path file = Files.writeString(dir.resolve("siblings.jsonl"), text.toString(), StandardCharsets.UTF_8);

        importFile(JSONL, DEMO, file, workspace());

        assertThat(rows(workspace(), "SELECT row_key FROM source_rubric ORDER BY source_position"))
                .containsExactly("r", "c", "a", "b");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "\"structure\": \"TREE\" | line 2: field structure must be EXPLICIT_PARENT or FLAT_PATH",
        "\"structure\": \"FLAT_PATH\", \"parentId\": \"0\" | line 2: field parentId must be null or absent in a FLAT_PATH dataset",
        "\"structure\": \"FLAT_PATH\", \"level\": 1 | line 2: field level must be null or absent in a FLAT_PATH dataset"
    })
    void recordLevelRulesApplyToOtherDatasetsToo(String structure, String message) throws IOException {
        String other = VALID.replace("\"demo\"", "\"other\"")
                .replace("\"structure\": \"EXPLICIT_PARENT\"", structure.strip());
        Path file = Files.writeString(dir.resolve("other.jsonl"), VALID + "\n" + other + "\n", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> importFile(JSONL, DEMO, file, workspace())).isInstanceOf(InputRejected.class)
                .hasMessage(message.strip());
        assertNoSnapshot();
    }

    @Test
    void otherDatasetsMayUseAnotherStructureAndLanguage() throws IOException {
        String other = VALID.replace("\"demo\"", "\"other\"").replace("EXPLICIT_PARENT", "FLAT_PATH")
                .replace("\"en\"", "\"de\"");
        Path file = Files.writeString(dir.resolve("mixed.jsonl"), VALID + "\n" + other + "\n", StandardCharsets.UTF_8);

        ImportResult result = importFile(JSONL, DEMO, file, workspace());

        assertThat(result.snapshot().counts().rubrics()).isEqualTo(1);
        assertThat(result.snapshot().counts().otherDatasetRecords()).isEqualTo(1);
    }

    @Test
    void metadataNumbersArePreservedExactly() throws IOException, SQLException {
        String metadata = "{\"precise\":0.1234567890123456789,\"scaled\":1.50,\"huge\":1E+400,"
                + "\"tiny\":-4.9E-400,\"big\":123456789012345678901234567890,\"nested\":[2.000,{\"x\":0.10}]}";
        Path file = Files.writeString(dir.resolve("numbers.jsonl"),
                VALID.replace("}", ", \"metadata\": " + metadata + "}") + "\n", StandardCharsets.UTF_8);

        importFile(JSONL, DEMO, file, workspace());

        // The stored text is compared as text, so no lossy number parsing takes part in the check.
        String raw = rows(workspace(), "SELECT raw_json FROM source_rubric").getFirst();
        String stored = JsonMapper.builder().build().readTree(raw).get("metadata").stringValue();
        assertThat(stored).isEqualTo(metadata);
    }
}
