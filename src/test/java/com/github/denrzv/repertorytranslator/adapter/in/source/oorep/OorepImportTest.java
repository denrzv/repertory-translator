package com.github.denrzv.repertorytranslator.adapter.in.source.oorep;

import static com.github.denrzv.repertorytranslator.support.TestImports.importFile;
import static com.github.denrzv.repertorytranslator.support.TestImports.rows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.coverage.CoverageReport;
import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.domain.coverage.ScopeCoverage;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import com.github.denrzv.repertorytranslator.support.OorepFixture;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class OorepImportTest {

    private static final String OOREP = OorepSourceReader.ADAPTER_ID;
    private static final String PUBLICUM = OorepFixture.PUBLICUM;
    private static final String KENT_DE = OorepFixture.KENT_DE;
    private static final String HEAD_PATH = OorepFixture.HEAD_PATH;
    private static final String SLEEP_PATH = OorepFixture.SLEEP_PATH;
    private static final String WAL_REJECTION = "the source is not a stable snapshot: a -wal file exists beside it";

    @TempDir
    Path root;

    private Path data;
    private Path workspace;

    @BeforeEach
    void setUp() throws IOException {
        data = Files.createDirectory(root.resolve("data"));
        workspace = root.resolve("ws");
    }

    private Path fixture() {
        return OorepFixture.base().buildIn(data);
    }

    private ImportResult importInput(Path input, String dataset) {
        return importFile(OOREP, dataset, input, workspace);
    }

    private ImportResult importPublicum(Path input) {
        return importInput(input, PUBLICUM);
    }

    private List<String> query(String sql) throws SQLException {
        return rows(workspace, sql);
    }

    private List<String> listing(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private List<String> fixtureTables(Path input) throws SQLException {
        List<String> names = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:"
                + input.toAbsolutePath().toUri().toString().replaceFirst("^file:///", "file:/") + "?mode=ro");
                Statement statement = connection.createStatement();
                ResultSet tables = statement.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'")) {
            while (tables.next()) {
                names.add(tables.getString(1));
            }
        }
        return names;
    }

    private void assertNothingPublishedAndNoCopy() throws SQLException, IOException {
        assertThat(query("SELECT count(*) FROM dataset_snapshot")).containsExactly("0");
        assertThat(query("SELECT count(*) FROM source_rubric")).containsExactly("0");
        assertThat(listing(workspace.resolve("tmp"))).isEmpty();
    }

    @Test
    void onlySelectedRepertoryIsImportedAndReferencesStayUntranslatable() throws IOException, SQLException {
        Path input = fixture();
        Files.setLastModifiedTime(input, java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L));
        var before = InputFingerprinter.standard().fingerprint(input);

        ImportResult result = importPublicum(input);

        assertThat(result.status()).isEqualTo(ImportResult.Status.IMPORTED);
        assertThat(InputFingerprinter.standard().fingerprint(input)).isEqualTo(before);
        assertThat(listing(data)).containsExactly(OorepFixture.FILE_NAME);
        assertThat(listing(workspace.resolve("tmp"))).isEmpty();
        assertThat(result.snapshot().ref().toString()).startsWith("publicum:oorep:1:");
        assertThat(result.snapshot().source().structureKind()).isEqualTo(StructureKind.FLAT_PATH);
        assertThat(result.snapshot().source().sourceLanguage()).isEqualTo("en");
        assertThat(result.snapshot().source().schemaFingerprint()).isEqualTo("oorep-schema-v1");
        assertThat(result.snapshot().counts().rubrics()).isEqualTo(3);
        assertThat(result.snapshot().counts().chapters()).isZero();
        assertThat(result.snapshot().counts().remedyLinks()).isEqualTo(5);
        assertThat(result.snapshot().counts().references()).isEqualTo(6);
        assertThat(result.snapshot().counts().otherDatasetRecords()).isZero();
        assertThat(result.snapshot().counts().quarantined().rows()).isZero();
        assertThat(result.snapshot().counts().quarantined().remedyLinks()).isEqualTo(1);
        assertThat(result.snapshot().counts().anomaliesByType()).isEqualTo(Map.of("MISSING_REFERENCE", 1L));

        assertThat(query("SELECT r.row_key, r.source_position, r.native_id, r.chapter_native_id, r.source_text,"
                + " r.scope, p.kind FROM source_rubric r JOIN rubric_path p USING (snapshot_id, row_key)"
                + " ORDER BY r.source_position")).containsExactly(
                "r1|1|1|3|" + HEAD_PATH + "|ALL|FLAT",
                "r3|3|2|3|" + HEAD_PATH + "|ALL|FLAT",
                "r4|4|0|-1|" + SLEEP_PATH + "|ALL|FLAT");
        assertThat(query("SELECT typeof(native_id), native_id FROM source_rubric WHERE row_key = 'r4'"))
                .containsExactly("integer|0");
        assertThat(query("SELECT raw_json FROM source_rubric WHERE row_key = 'r1'")).containsExactly(
                "{\"abbrev\":\"publicum\",\"chapterid\":3,\"fullpath\":\"Head (Head, Pain)\",\"id\":1,"
                        + "\"ismother\":null,\"mother\":null,\"path\":null,\"textt\":null}");
        assertThat(query("SELECT count(*) FROM source_rubric WHERE supplied_ru IS NOT NULL"
                + " OR supplied_comment_ru IS NOT NULL OR supplied_ru_source IS NOT NULL")).containsExactly("0");
        assertThat(query("SELECT count(*) FROM source_rubric WHERE source_text LIKE '%Kopf%'")).containsExactly("0");

        assertThat(query("SELECT source_position, rubric_native_id, remedy_native_id, grade, author_code, flags,"
                + " resolution, resolved_row_key, eligibility FROM source_remedy_link ORDER BY source_position"))
                .containsExactly(
                        "1|1|1|2|null|null|RESOLVED|r1|ELIGIBLE",
                        "2|1|1|2|null|null|RESOLVED|r1|ELIGIBLE",
                        "3|2|2|3|null|null|RESOLVED|r3|ELIGIBLE",
                        "4|999|1|1|null|null|MISSING|null|QUARANTINED",
                        "6|0|3|1|null|null|RESOLVED|r4|ELIGIBLE");
        assertThat(query("SELECT raw_json FROM source_remedy_link WHERE source_position = 1")).containsExactly(
                "{\"abbrev\":\"publicum\",\"chapterid\":-1,\"remedyid\":1,\"rubricid\":1,\"weight\":2}");
        assertThat(query("SELECT type, row_keys_json, source_position FROM import_anomaly"
                + " WHERE type = 'MISSING_REFERENCE'")).containsExactly("MISSING_REFERENCE|[]|4");

        assertThat(query("SELECT table_name, source_position FROM source_reference_record"
                + " ORDER BY table_name, source_position")).containsExactly(
                "info|1", "metadata|1", "metadata|2", "remedy|1", "remedy|2", "remedy|3");
        assertThat(query("SELECT count(*) FROM source_reference_record WHERE table_name = 'info'"))
                .containsExactly("1");
        assertThat(query("SELECT record_json FROM source_reference_record WHERE table_name = 'remedy'"
                + " AND source_position = 2")).containsExactly(
                "{\"id\":2,\"nameabbrev\":\"B\",\"namealt\":null,\"namelong\":\"Beta synthetic\"}");
        assertThat(query("SELECT record_json FROM source_reference_record WHERE table_name = 'info' AND"
                + " source_position = 1")).singleElement().asString()
                .contains("\"abbrev\":\"publicum\"", "\"languag\":\"en\"")
                .doesNotContain(KENT_DE);
    }

    @Test
    void kentDeIsSelectedWithGermanLanguageAndOnlyItsRows() throws SQLException {
        ImportResult result = importInput(fixture(), KENT_DE);

        assertThat(result.snapshot().ref().toString()).startsWith("kent-de:oorep:1:");
        assertThat(result.snapshot().source().sourceLanguage()).isEqualTo("de");
        assertThat(result.snapshot().counts().rubrics()).isEqualTo(1);
        assertThat(result.snapshot().counts().remedyLinks()).isEqualTo(1);
        assertThat(result.snapshot().counts().anomaliesByType()).isEmpty();
        assertThat(query("SELECT row_key, native_id, source_text FROM source_rubric"))
                .containsExactly("r2|50|Kopf (Kopf, Schmerz)");
        assertThat(query("SELECT table_name, source_position FROM source_reference_record ORDER BY table_name,"
                + " source_position")).containsExactly(
                "info|2", "metadata|1", "metadata|2", "remedy|1", "remedy|2", "remedy|3");
    }

    @Test
    void unreadTablesAreIgnored() throws SQLException {
        Path input = fixture();
        assertThat(fixtureTables(input)).contains("rubric_search", "mm_notes", "mm_remedy_notes", "sqlite_stat1");

        ImportResult result = importPublicum(input);

        assertThat(result.status()).isEqualTo(ImportResult.Status.IMPORTED);
        assertThat(result.snapshot().counts().rubrics()).isEqualTo(3);
    }

    @Test
    void extraRubricColumnIsRejectedWithoutLabelText() throws IOException, SQLException {
        Path input = OorepFixture.base().extraRubricColumn().buildIn(data);

        assertThatThrownBy(() -> importPublicum(input)).isInstanceOf(InputRejected.class)
                .hasMessage("schema drift: unexpected column rubric.extra_note")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Head", "Sleep"));
        assertNothingPublishedAndNoCopy();
        assertThat(listing(data)).containsExactly(OorepFixture.FILE_NAME);
    }

    @Test
    void wrongSchemaVersionIsRejectedWithoutItsValue() throws IOException, SQLException {
        Path input = OorepFixture.base().schemaVersion("9").buildIn(data);

        assertThatThrownBy(() -> importPublicum(input)).isInstanceOf(InputRejected.class)
                .hasMessage("schema drift: metadata.schema_version is not 1")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("9"));
        assertNothingPublishedAndNoCopy();
    }

    @Test
    void pendingWriteAheadLogIsRejectedAndNothingIsModified() throws IOException, SQLException {
        Path input = fixture();
        Path wal = Files.createFile(data.resolve(OorepFixture.FILE_NAME + "-wal"));
        var before = InputFingerprinter.standard().fingerprint(input);

        assertThatThrownBy(() -> importPublicum(input)).isInstanceOf(InputRejected.class)
                .hasMessage(WAL_REJECTION);
        assertThat(InputFingerprinter.standard().fingerprint(input)).isEqualTo(before);
        assertThat(wal).isEmptyFile();
        assertNothingPublishedAndNoCopy();
    }

    @Test
    void unknownRepertoryIsRejected() throws IOException, SQLException {
        Path input = fixture();

        assertThatThrownBy(() -> importInput(input, "boericke")).isInstanceOf(InputRejected.class)
                .hasMessage("the source has no repertory boericke");
        assertNothingPublishedAndNoCopy();
    }

    @Test
    void ambiguousRepertoryIsRejected() throws IOException, SQLException {
        Path input = OorepFixture.base().duplicatePublicumInfo().buildIn(data);

        assertThatThrownBy(() -> importPublicum(input)).isInstanceOf(InputRejected.class)
                .hasMessage("the source has several repertories publicum");
        assertNothingPublishedAndNoCopy();
    }

    @Test
    void unsupportedLanguageIsRejected() throws IOException, SQLException {
        Path input = OorepFixture.base().language(PUBLICUM, "fr").buildIn(data);

        assertThatThrownBy(() -> importPublicum(input)).isInstanceOf(InputRejected.class)
                .hasMessage("info.languag must be en or de");
        assertNothingPublishedAndNoCopy();
    }

    static Stream<String> nullOrBlankFullpaths() {
        return Stream.of(null, "", "   ", "\t");
    }

    @ParameterizedTest
    @MethodSource("nullOrBlankFullpaths")
    void nullOrBlankFullpathIsRejectedNamingItsRowidOnly(String fullpath) throws IOException, SQLException {
        Path input = OorepFixture.base().addPublicumRubric(8, 3, fullpath).buildIn(data);

        assertThatThrownBy(() -> importPublicum(input)).isInstanceOf(InputRejected.class)
                .hasMessage("rubric.fullpath is blank at rowid 5")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Head", "Sleep"));
        assertNothingPublishedAndNoCopy();
    }

    @Test
    void repeatedNativeIdsAreStoredAndQuarantined() throws SQLException {
        Path input = OorepFixture.base().addPublicumRubric(7, 3, "Itch (Itch)")
                .addPublicumRubric(7, 3, "Itch (Itch, worse)").buildIn(data);

        ImportResult result = importPublicum(input);

        assertThat(result.snapshot().counts().rubrics()).isEqualTo(5);
        assertThat(result.snapshot().counts().anomaliesByType()).containsEntry("DUPLICATE_NATIVE_ID", 1L);
        assertThat(result.snapshot().counts().quarantined().rows()).isEqualTo(2);
        assertThat(query("SELECT r.row_key, r.native_id, p.eligibility, p.quarantine_reasons_json"
                + " FROM source_rubric r JOIN rubric_path p USING (snapshot_id, row_key)"
                + " WHERE r.native_id = 7 ORDER BY r.row_key")).containsExactly(
                "r5|7|QUARANTINED|[\"DUPLICATE_NATIVE_ID\"]",
                "r6|7|QUARANTINED|[\"DUPLICATE_NATIVE_ID\"]");
        assertThat(query("SELECT row_keys_json FROM import_anomaly WHERE type = 'DUPLICATE_NATIVE_ID'"))
                .containsExactly("[\"r5\",\"r6\"]");
    }

    @Test
    void repeatedLinksAreKeptAndOrphanLinkIsQuarantined() throws SQLException {
        ImportResult result = importPublicum(fixture());

        assertThat(result.snapshot().counts().remedyLinks()).isEqualTo(5);
        assertThat(query("SELECT count(*) FROM source_remedy_link WHERE source_position IN (1, 2)"
                + " AND resolution = 'RESOLVED' AND eligibility = 'ELIGIBLE'")).containsExactly("2");
        assertThat(query("SELECT resolution, resolved_row_key, eligibility FROM source_remedy_link"
                + " WHERE source_position = 4")).containsExactly("MISSING|null|QUARANTINED");
        assertThat(query("SELECT type FROM import_anomaly WHERE type = 'MISSING_REFERENCE'"))
                .containsExactly("MISSING_REFERENCE");
    }

    @Test
    void weightIsTheGradeAndOutOfRangeLinksAreQuarantined() throws SQLException {
        Path input = OorepFixture.base().addPublicumLink(2, 2, 5, -1).buildIn(data);

        ImportResult result = importPublicum(input);

        assertThat(result.snapshot().counts().anomaliesByType()).containsEntry("GRADE_OUT_OF_RANGE", 1L);
        assertThat(query("SELECT source_position, resolution, resolved_row_key, eligibility, quarantine_reasons_json"
                + " FROM source_remedy_link WHERE source_position = 7"))
                .containsExactly("7|RESOLVED|r3|QUARANTINED|[\"GRADE_OUT_OF_RANGE\"]");
        assertThat(query("SELECT row_keys_json FROM import_anomaly WHERE type = 'GRADE_OUT_OF_RANGE'"))
                .containsExactly("[\"r3\"]");
    }

    @Test
    void columnOrderIsNotCompared() throws SQLException {
        Path input = OorepFixture.base().reorderRemedyColumns().buildIn(data);

        ImportResult result = importPublicum(input);

        assertThat(result.snapshot().counts().references()).isEqualTo(6);
        assertThat(query("SELECT record_json FROM source_reference_record WHERE table_name = 'remedy'"
                + " AND source_position = 1")).containsExactly(
                "{\"id\":1,\"nameabbrev\":\"A\",\"namealt\":\"Alpha alt\",\"namelong\":\"Alpha synthetic\"}");
    }

    @Test
    void coverageCountsRubricRowsAndReferencesAreNotLabels() throws SQLException {
        importPublicum(fixture());

        CoverageReport report = TestImports.coverage(PUBLICUM, workspace);

        assertThat(report.scopes()).extracting(s -> s.scope().key()).containsExactly("ALL");
        assertThat(query("SELECT count(*) FROM source_reference_record")).containsExactly("6");
        assertThat(query("SELECT count(*) FROM source_rubric")).containsExactly("3");
        ScopeCoverage all = report.scopes().getFirst();
        assertThat(all.labels().rows()).isEqualTo(3);
        assertThat(all.labels().supplied()).isZero();
        assertThat(all.labels().gaps()).isEqualTo(3);
        assertThat(all.remedyLinked()).isEqualTo(new ScopeCoverage.RemedyLinked(3, 0));
    }

    @Test
    void privateCopyIsRemovedAfterSuccessAndRejection() throws IOException, SQLException {
        importPublicum(fixture());
        assertThat(listing(workspace.resolve("tmp"))).isEmpty();

        Path rejectedData = Files.createDirectory(root.resolve("rejected-data"));
        Path rejectedWorkspace = root.resolve("rejected-ws");
        Path rejected = OorepFixture.base().addPublicumRubric(8, 3, " ").buildIn(rejectedData);
        assertThatThrownBy(() -> importFile(OOREP, PUBLICUM, rejected, rejectedWorkspace))
                .isInstanceOf(InputRejected.class);
        assertThat(listing(rejectedWorkspace.resolve("tmp"))).isEmpty();
        assertThat(query("SELECT count(*) FROM dataset_snapshot")).containsExactly("1");
    }
}
