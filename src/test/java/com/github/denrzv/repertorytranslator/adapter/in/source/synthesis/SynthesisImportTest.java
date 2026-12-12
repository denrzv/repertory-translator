package com.github.denrzv.repertorytranslator.adapter.in.source.synthesis;

import static com.github.denrzv.repertorytranslator.support.TestImports.importFile;
import static com.github.denrzv.repertorytranslator.support.TestImports.rows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.in.source.jsonl.JsonlSourceReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.sqlite.SqliteWorkspaceStorage;
import com.github.denrzv.repertorytranslator.application.coverage.CoverageReport;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.ImportSnapshotService;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.SourceDescription;
import com.github.denrzv.repertorytranslator.application.importing.SourceReader;
import com.github.denrzv.repertorytranslator.application.importing.SourceReaders;
import com.github.denrzv.repertorytranslator.application.importing.SourceSink;
import com.github.denrzv.repertorytranslator.application.importing.TemporaryFiles;
import com.github.denrzv.repertorytranslator.domain.coverage.ScopeCoverage;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.support.SynthesisFixture;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SynthesisImportTest {

    private static final String SYNTHESIS = "synthesis";
    private static final String KENT = "kent";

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
        return SynthesisFixture.base().buildIn(data);
    }

    private ImportResult importInput(Path input) {
        return importFile(SYNTHESIS, KENT, input, workspace);
    }

    private List<String> query(String sql) throws SQLException {
        return rows(workspace, sql);
    }

    private List<String> listing(Path dir) throws IOException {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private void assertNothingPublishedAndNoCopy() throws SQLException, IOException {
        assertThat(query("SELECT count(*) FROM dataset_snapshot")).containsExactly("0");
        assertThat(query("SELECT count(*) FROM source_rubric")).containsExactly("0");
        assertThat(listing(workspace.resolve("tmp"))).isEmpty();
    }

    @Test
    void fixtureIsIntactAndMatchesTheContractFingerprint() throws SQLException {
        Path file = fixture();
        Map<String, SynthesisContract.Table> actual = new TreeMap<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement statement = connection.createStatement()) {
            try (ResultSet check = statement.executeQuery("PRAGMA integrity_check")) {
                check.next();
                assertThat(check.getString(1)).isEqualTo("ok");
            }
            for (SynthesisContract.Table table : SynthesisContract.TABLES.values()) {
                List<SynthesisContract.Column> columns = new java.util.ArrayList<>();
                try (ResultSet info = statement.executeQuery("PRAGMA table_info(" + table.name() + ")")) {
                    while (info.next()) {
                        String name = info.getString("name");
                        columns.add(new SynthesisContract.Column(name, info.getString("type").toLowerCase(),
                                info.getInt("pk"), table.columns().stream().filter(c -> c.name().equals(name))
                                        .findFirst().orElseThrow().storageClasses()));
                    }
                }
                actual.put(table.name(), new SynthesisContract.Table(table.name(), columns));
            }
        }
        assertThat(SynthesisContract.fingerprintOf(actual)).isEqualTo(SynthesisContract.fingerprint());
    }

    @Test
    void importPreservesRowsAndLeavesTheInputAndItsDirectoryUntouched() throws IOException, SQLException {
        Path input = fixture();
        Files.setLastModifiedTime(input, FileTime.fromMillis(1_700_000_000_000L));
        var before = InputFingerprinter.standard().fingerprint(input);

        ImportResult result = importInput(input);

        assertThat(result.status()).isEqualTo(ImportResult.Status.IMPORTED);
        assertThat(InputFingerprinter.standard().fingerprint(input)).isEqualTo(before);
        assertThat(listing(data)).containsExactly(SynthesisFixture.FILE_NAME);
        assertThat(listing(workspace.resolve("tmp"))).isEmpty();
        assertThat(result.snapshot().counts().rubrics()).isEqualTo(16);
        assertThat(query("SELECT raw_json FROM source_rubric WHERE row_key = 'r4'")).containsExactly(
                "{\"chapter_id\":2,\"comment_ru\":null,\"id\":202,\"level\":3,\"n_children\":0,\"n_remedies\":1,"
                        + "\"parent_id\":201,\"see_also\":\"Pain, stitching\",\"text\":\"Stitching\","
                        + "\"text_ru\":\"Колющая\",\"text_ru_source\":\"test text\"}");
    }

    @Test
    void childStoredBeforeParentResolvesThroughIt() throws SQLException {
        importInput(fixture());

        assertThat(query("SELECT r.source_position, p.kind, p.parent_row_key, p.depth FROM source_rubric r"
                + " JOIN rubric_path p USING (snapshot_id, row_key) WHERE r.row_key = 'r6'"))
                .containsExactly("6|RESOLVED|r7|2");
    }

    @Test
    void suppliedValuesAreStoredVerbatim() throws SQLException {
        importInput(fixture());

        assertThat(query("SELECT supplied_ru, supplied_comment_ru, supplied_ru_source FROM source_rubric"
                + " WHERE row_key = 'r7'")).containsExactly("Сторона|synthetic comment|test parent+text");
        assertThat(query("SELECT '[' || supplied_ru || ']' FROM source_rubric WHERE row_key = 'r5'"))
                .containsExactly("[   ]");
    }

    @Test
    void chaptersAndScopesArePreserved() throws SQLException {
        importInput(fixture());

        assertThat(query("SELECT native_id, name, supplied_name_ru, scope FROM source_chapter ORDER BY source_position"))
                .containsExactly("1|Personal|Личное|CHAPTER:1", "2|Head chapter|Глава|MAIN",
                        "3|Skin chapter|null|MAIN", "43|Old Symptoms|Старые симптомы|CHAPTER:43");
        assertThat(query("SELECT scope, count(*) FROM source_rubric GROUP BY scope ORDER BY scope"))
                .containsExactly("CHAPTER:1|1", "CHAPTER:43|2", "MAIN|13");
    }

    @Test
    void remedyLinksAreKeptWithoutDeduplication() throws SQLException {
        ImportResult result = importInput(fixture());

        assertThat(result.snapshot().counts().remedyLinks()).isEqualTo(7);
        assertThat(query("SELECT source_position, grade, author_code, flags, resolution, resolved_row_key, eligibility"
                + " FROM source_remedy_link ORDER BY source_position")).containsExactly(
                "1|2|10|0|RESOLVED|r2|ELIGIBLE", "2|3|11|0|RESOLVED|r2|ELIGIBLE", "3|1|10|0|RESOLVED|r3|ELIGIBLE",
                "4|5|10|0|RESOLVED|r4|QUARANTINED", "5|2|10|0|AMBIGUOUS|null|QUARANTINED",
                "6|2|10|1|MISSING|null|QUARANTINED", "7|2|10|0|RESOLVED|r2|ELIGIBLE");
        assertThat(query("SELECT type, row_keys_json FROM import_anomaly WHERE type LIKE '%REFERENCE'"
                + " OR type = 'GRADE_OUT_OF_RANGE' ORDER BY seq")).containsExactly("GRADE_OUT_OF_RANGE|[\"r4\"]",
                "AMBIGUOUS_REFERENCE|[\"r8\",\"r9\"]", "MISSING_REFERENCE|[]");
    }

    @Test
    void anomaliesAndQuarantineMatchTheFixture() {
        ImportResult result = importInput(fixture());

        assertThat(result.snapshot().counts().anomaliesByType()).isEqualTo(Map.of("DUPLICATE_NATIVE_ID", 1L,
                "LEVEL_MISMATCH", 1L, "CHAPTER_MISMATCH", 1L, "AMBIGUOUS_REFERENCE", 1L, "MISSING_REFERENCE", 1L,
                "GRADE_OUT_OF_RANGE", 1L));
        assertThat(result.snapshot().counts().quarantined().rows()).isEqualTo(6);
        assertThat(result.snapshot().counts().quarantined().remedyLinks()).isEqualTo(3);
    }

    @Test
    void referenceRecordsAreStoredVerbatimAndUnresolved() throws SQLException {
        ImportResult result = importInput(fixture());

        assertThat(result.snapshot().counts().references()).isEqualTo(8);
        assertThat(query("SELECT table_name, count(*) FROM source_reference_record GROUP BY table_name"
                + " ORDER BY table_name")).containsExactly("author|2", "note|2", "remedy|3", "rubric_image|1");
        assertThat(query("SELECT record_json FROM source_reference_record WHERE table_name = 'note'"
                + " AND source_position = 2")).containsExactly("{\"author_code\":77,\"grade\":null,\"remedy_code\":null,"
                + "\"rubric_id\":201,\"text\":\"note naming an unknown author\",\"type\":1}");
    }

    @Test
    void coverageReportsMainThenChaptersThenTotal() {
        importInput(fixture());

        CoverageReport report = TestImports.coverage(KENT, workspace);

        assertThat(report.scopes()).extracting(s -> s.scope().key())
                .containsExactly("MAIN", "CHAPTER:1", "CHAPTER:43", "TOTAL");
        assertThat(report.scopes().get(1).scope().displayName()).isEqualTo("Personal");
        assertThat(report.scopes().get(2).scope().displayName()).isEqualTo("Old Symptoms");
        ScopeCoverage main = report.scopes().getFirst();
        assertThat(main.labels()).isEqualTo(new ScopeCoverage.Labels(13, 9, 4, 26));
        assertThat(main.paths()).isEqualTo(new ScopeCoverage.Paths(8, 0));
        assertThat(main.quarantinedRows()).isEqualTo(6);
        assertThat(main.remedyLinked()).isEqualTo(new ScopeCoverage.RemedyLinked(2, 1));
        ScopeCoverage total = report.scopes().getLast();
        assertThat(total.labels()).isEqualTo(new ScopeCoverage.Labels(16, 9, 7, 61));
        assertThat(total.paths().complete()).isEqualTo(8);
    }

    @Test
    void pendingWriteAheadLogIsRejectedAndNothingIsModified() throws IOException, SQLException {
        Path input = fixture();
        Path wal = Files.createFile(data.resolve(SynthesisFixture.FILE_NAME + "-wal"));
        var before = InputFingerprinter.standard().fingerprint(input);

        assertThatThrownBy(() -> importInput(input)).isInstanceOf(InputRejected.class)
                .hasMessage("the source is not a stable snapshot: a -wal file exists beside it");
        assertThat(InputFingerprinter.standard().fingerprint(input)).isEqualTo(before);
        assertThat(wal).isEmptyFile();
        assertThat(query("SELECT count(*) FROM dataset_snapshot")).containsExactly("0");
    }

    /** Decorates the real reader so a test can act on the input right after reading finishes. */
    private static ImportSnapshotService serviceWithAfterRead(Consumer<Path> afterRead) {
        SynthesisSourceReader real = new SynthesisSourceReader();
        SourceReader decorated = new SourceReader() {
            @Override
            public String adapterId() {
                return real.adapterId();
            }

            @Override
            public int adapterVersion() {
                return real.adapterVersion();
            }

            @Override
            public void checkSourceStable(Path input) {
                real.checkSourceStable(input);
            }

            @Override
            public SourceDescription read(Path input, DatasetId dataset, TemporaryFiles files, SourceSink sink) {
                SourceDescription description = real.read(input, dataset, files, sink);
                afterRead.accept(input);
                return description;
            }
        };
        return new ImportSnapshotService(new SourceReaders(List.of(decorated, new JsonlSourceReader())),
                new LocalWorkspaceGuard(), new SqliteWorkspaceStorage(TestImports.CLOCK), InputFingerprinter.standard());
    }

    private static void run(IoAction action) {
        try {
            action.run();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @FunctionalInterface
    private interface IoAction {
        void run() throws IOException;
    }

    @Test
    void sidecarAppearingAfterReadingRejectsBeforePublishing() throws IOException, SQLException {
        Path input = fixture();
        ImportSnapshotService service = serviceWithAfterRead(path -> run(
                () -> Files.createFile(path.resolveSibling(path.getFileName() + "-wal"))));

        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest(SYNTHESIS, KENT, input, workspace, null, null,
                null))).isInstanceOf(InputRejected.class).hasMessageContaining("not a stable snapshot");
        assertNothingPublishedAndNoCopy();
    }

    @Test
    void contentChangingDuringReadingRejects() throws IOException, SQLException {
        Path input = fixture();
        ImportSnapshotService service = serviceWithAfterRead(path -> run(
                () -> Files.write(path, new byte[] {0}, StandardOpenOption.APPEND)));

        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest(SYNTHESIS, KENT, input, workspace, null, null,
                null))).isInstanceOf(InputRejected.class).hasMessage("the source changed during import");
        assertNothingPublishedAndNoCopy();
    }

    @Test
    void sidecarBesideAlreadyRegisteredInputIsRejected() throws IOException, SQLException {
        Path input = fixture();
        ImportResult first = importInput(input);
        Files.createFile(data.resolve(SynthesisFixture.FILE_NAME + "-journal"));

        assertThatThrownBy(() -> importInput(input)).isInstanceOf(InputRejected.class)
                .hasMessage("the source is not a stable snapshot: a -journal file exists beside it");
        assertThat(query("SELECT snapshot_ref, content_digest FROM dataset_snapshot")).containsExactly(
                first.snapshot().ref() + "|" + first.snapshot().source().contentDigest());
    }

    @Test
    void symbolicLinkToInputWithWriteAheadLogIsRejected() throws IOException, SQLException {
        Path input = fixture();
        Path links = Files.createDirectory(root.resolve("links"));
        Path link = Files.createSymbolicLink(links.resolve("link.sqlite"), input);
        Path wal = Files.createFile(data.resolve(SynthesisFixture.FILE_NAME + "-wal"));
        var before = InputFingerprinter.standard().fingerprint(input);

        assertThatThrownBy(() -> importInput(link)).isInstanceOf(InputRejected.class)
                .hasMessage("the source is not a stable snapshot: a -wal file exists beside it");
        assertThat(InputFingerprinter.standard().fingerprint(input)).isEqualTo(before);
        assertThat(wal).isEmptyFile();
        assertThat(listing(links)).containsExactly("link.sqlite");
        assertThat(query("SELECT count(*) FROM dataset_snapshot")).containsExactly("0");
    }

    @Test
    void symbolicLinkToAlreadyRegisteredInputWithWriteAheadLogIsRejected() throws IOException, SQLException {
        Path input = fixture();
        ImportResult first = importInput(input);
        Path links = Files.createDirectory(root.resolve("links"));
        Path link = Files.createSymbolicLink(links.resolve("link.sqlite"), input);
        assertThat(importInput(link).status()).isEqualTo(ImportResult.Status.ALREADY_REGISTERED);
        Files.createFile(data.resolve(SynthesisFixture.FILE_NAME + "-wal"));

        assertThatThrownBy(() -> importInput(link)).isInstanceOf(InputRejected.class)
                .hasMessage("the source is not a stable snapshot: a -wal file exists beside it");
        assertThat(query("SELECT snapshot_ref, content_digest FROM dataset_snapshot")).containsExactly(
                first.snapshot().ref() + "|" + first.snapshot().source().contentDigest());
    }

    @Test
    void writeAheadLogAppearingBesideTheLinkTargetDuringImportIsRejected() throws IOException, SQLException {
        Path input = fixture();
        Path links = Files.createDirectory(root.resolve("links"));
        Path link = Files.createSymbolicLink(links.resolve("link.sqlite"), input);
        ImportSnapshotService service = serviceWithAfterRead(path -> run(
                () -> Files.createFile(data.resolve(SynthesisFixture.FILE_NAME + "-wal"))));

        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest(SYNTHESIS, KENT, link, workspace, null, null,
                null))).isInstanceOf(InputRejected.class).hasMessageContaining("not a stable snapshot");
        assertNothingPublishedAndNoCopy();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "missing-column | schema drift: missing column rubric.text_ru_source",
        "extra-column | schema drift: unexpected column rubric_remedy.weight",
        "generated-rowid | schema drift: rubric.rowid is a generated or hidden column",
        "missing-table | schema drift: missing table rubric_image",
        "changed-type | schema drift: rubric.level is declared text, expected int",
        "without-rowid | schema drift: rubric is a WITHOUT ROWID table",
        "real-level | rubric.level has storage class real at rowid 5",
        "invalid-utf8 | rubric.text at rowid 4 is not valid UTF-8",
        "cycle | cycle in parent links between row keys r2, r4, r3"
    })
    void hardErrorsRejectWithoutLabelTextAndLeaveNothing(String patch, String message) throws IOException, SQLException {
        Path input = SynthesisFixture.base().patch(patch).buildIn(data);

        assertThatThrownBy(() -> importInput(input)).isInstanceOf(InputRejected.class).hasMessage(message)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Stitching").doesNotContain("Head"));
        assertNothingPublishedAndNoCopy();
        assertThat(listing(data)).containsExactly(SynthesisFixture.FILE_NAME);
    }

    @Test
    void utf16DatabaseIsRejected() throws IOException, SQLException {
        Path input = SynthesisFixture.base().encoding("UTF-16le").buildIn(data);

        assertThatThrownBy(() -> importInput(input)).isInstanceOf(InputRejected.class)
                .hasMessage("the source text encoding is UTF-16le, expected UTF-8");
        assertNothingPublishedAndNoCopy();
    }
}
