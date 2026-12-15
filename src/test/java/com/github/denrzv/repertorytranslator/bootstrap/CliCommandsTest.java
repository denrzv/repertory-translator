package com.github.denrzv.repertorytranslator.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceLock;
import com.github.denrzv.repertorytranslator.support.OorepFixture;
import com.github.denrzv.repertorytranslator.support.SynthesisFixture;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** In-process tests of the {@code import} and {@code coverage} subcommands through {@link Main#execute}. */
class CliCommandsTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String IMPORT = "import";
    private static final String COVERAGE = "coverage";
    private static final String ADAPTER = "--adapter";
    private static final String JSONL = "jsonl";
    private static final String DATASET = "--dataset";
    private static final String INPUT = "--input";
    private static final String WORKSPACE = "--workspace";
    private static final String SNAPSHOT = "--snapshot";
    private static final String JSON = "--json";
    private static final String RIGHTS = "--rights";
    private static final String DEMO = "demo";
    private static final String TREE = "synthetic-tree";
    private static final Path EXAMPLE = Path.of("examples/rubrics.jsonl");
    private static final Path FIXTURE = Path.of("src/test/resources/fixtures/jsonl/tree.jsonl");

    record Run(int exit, String out, String err) {

        JsonNode json() {
            return MAPPER.readTree(out);
        }
    }

    @TempDir
    Path dir;

    private Path ws;

    @BeforeEach
    void setUp() {
        ws = dir.resolve("ws");
    }

    static Run run(Object... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        String[] strings = Stream.of(args).map(String::valueOf).toArray(String[]::new);
        int exit = Main.execute(strings, new PrintWriter(out), new PrintWriter(err));
        return new Run(exit, out.toString(), err.toString());
    }

    private Run importJsonl(String dataset, Path input, Object... extra) {
        List<Object> args = new ArrayList<>(List.of(IMPORT, ADAPTER, JSONL, DATASET, dataset, INPUT, input,
                WORKSPACE, ws));
        args.addAll(List.of(extra));
        return run(args.toArray());
    }

    private static void assertRejected(Run run, int exit, String message) {
        assertThat(run.exit()).isEqualTo(exit);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).startsWith("repertory: " + message).endsWith(System.lineSeparator())
                .hasLineCount(1);
    }

    private Path database() {
        return ws.resolve("workspace.sqlite");
    }

    // cli-contract

    @Test
    void rootHelpListsSubcommands() {
        Run run = run("--help");

        assertThat(run.exit()).isZero();
        assertThat(run.out()).contains("import", "coverage", "memory", "glossary", "plan", "provider", "3 rejected");
    }

    @Test
    void subcommandHelpPrintsUsage() {
        assertThat(run(IMPORT, "--help")).satisfies(r -> {
            assertThat(r.exit()).isZero();
            assertThat(r.out()).contains("--adapter", "--rights", "Examples:", "synthesis", "jsonl", "oorep");
            assertThat(r.err()).isEmpty();
        });
        assertThat(run(COVERAGE, "--help").out()).contains("--snapshot", "--json");
    }

    @Test
    void unknownSubcommandOptionIsUsageError() {
        Run run = run(COVERAGE, "--bogus", DATASET, DEMO);

        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("Unknown option: '--bogus'");
    }

    @Test
    void missingRequiredOptionIsUsageError() {
        Run run = run(IMPORT, ADAPTER, JSONL, DATASET, DEMO);

        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("--input");
    }

    @Test
    void successfulImportSummaryInJson() {
        Run run = importJsonl(TREE, EXAMPLE, JSON);

        assertThat(run.exit()).isZero();
        assertThat(run.err()).isEmpty();
        JsonNode json = run.json();
        assertThat(json.get("status").stringValue()).isEqualTo("IMPORTED");
        assertThat(json.get("reference").stringValue()).startsWith("synthetic-tree:jsonl:1:");
        assertThat(json.get("rows").longValue()).isEqualTo(3);
        assertThat(json.get("anomalies").isObject()).isTrue();
        assertThat(json.get("quarantined").get("rows").longValue()).isZero();
        assertThat(run.out().strip()).doesNotContain("\n");
    }

    @Test
    void oorepAdapterAccepted() throws IOException {
        Path input = OorepFixture.base().buildIn(Files.createDirectory(dir.resolve("oorep-data")));

        Run run = run(IMPORT, ADAPTER, "oorep", DATASET, OorepFixture.PUBLICUM, INPUT, input, WORKSPACE, ws, JSON);

        assertThat(run.exit()).as(run.err()).isZero();
        assertThat(run.err()).isEmpty();
        JsonNode json = run.json();
        assertThat(json.get("status").stringValue()).isEqualTo("IMPORTED");
        assertThat(json.get("reference").stringValue()).startsWith("publicum:oorep:1:");
        assertThat(run.out().strip()).doesNotContain("\n");
    }

    @Test
    void missingInputFileIsUsageError() {
        Run run = importJsonl(DEMO, dir.resolve("does-not-exist.jsonl"));

        assertRejected(run, 2, "the input file does not exist");
        assertThat(ws).doesNotExist();
    }

    @Test
    void rejectedInputExitsThree() {
        Run run = importJsonl(DEMO, Path.of("src/test/resources/fixtures/jsonl/error-unknown-field.jsonl"));

        assertRejected(run, 3, "line 1: unknown field parentKey");
    }

    @Test
    void coverageLeavesTheWorkspaceUnchanged() throws IOException {
        importJsonl(TREE, EXAMPLE);
        byte[] before = Files.readAllBytes(database());
        List<String> entries = listing(ws);

        Run run = run(COVERAGE, DATASET, TREE, WORKSPACE, ws);

        assertThat(run.exit()).isZero();
        assertThat(run.err()).isEmpty();
        assertThat(run.out()).contains("Coverage basis: SUPPLIED", "All rows");
        assertThat(Files.readAllBytes(database())).isEqualTo(before);
        assertThat(listing(ws)).isEqualTo(entries);
    }

    private static List<String> listing(Path directory) throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            return paths.map(directory::relativize).map(Path::toString).sorted().toList();
        }
    }

    // dataset-registry

    @Test
    void invalidDatasetIdIsRejectedBeforeAnything() {
        Run run = importJsonl("Bad ID", EXAMPLE);

        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("dataset");
        assertThat(ws).doesNotExist();
    }

    @Test
    void sameInputGivesTheSameReferenceInTwoWorkspaces() {
        String first = importJsonl(TREE, EXAMPLE, JSON).json().get("reference").stringValue();
        ws = dir.resolve("other");
        String second = importJsonl(TREE, EXAMPLE, JSON).json().get("reference").stringValue();

        assertThat(second).isEqualTo(first).matches(".*:[0-9a-f]{64}");
    }

    @Test
    void referencesSharingADigestPrefixAreSelectedExactly() throws SQLException {
        String first = importJsonl(DEMO, FIXTURE, JSON).json().get("reference").stringValue();
        String digest = first.substring(first.lastIndexOf(':') + 1);
        String sibling = digest.substring(0, 16) + "0".repeat(48);
        String second = "demo:jsonl:1:" + sibling;
        copySnapshot(first, second, sibling);

        assertThat(run(COVERAGE, DATASET, DEMO, SNAPSHOT, first, WORKSPACE, ws, JSON).json()
                .get("snapshot").get("reference").stringValue()).isEqualTo(first);
        assertThat(run(COVERAGE, DATASET, DEMO, SNAPSHOT, second, WORKSPACE, ws, JSON).json()
                .get("snapshot").get("reference").stringValue()).isEqualTo(second);
        Run abbreviated = run(COVERAGE, DATASET, DEMO, SNAPSHOT, "demo:jsonl:1:" + digest.substring(0, 16),
                WORKSPACE, ws);
        assertThat(abbreviated.exit()).isEqualTo(2);
        assertThat(abbreviated.out()).isEmpty();
        assertThat(abbreviated.err()).contains("unknown snapshot", first, second);
        Run ambiguous = run(COVERAGE, DATASET, DEMO, WORKSPACE, ws);
        assertThat(ambiguous.exit()).isEqualTo(2);
        assertThat(ambiguous.out()).isEmpty();
        assertThat(ambiguous.err()).contains("several snapshots", first, second);
    }

    /** Inserts a published copy of a snapshot's metadata row under another digest, without rows. */
    private void copySnapshot(String reference, String newReference, String newDigest) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database());
                Statement statement = connection.createStatement()) {
            List<String> columns = new ArrayList<>();
            try (var rows = statement.executeQuery("SELECT name FROM pragma_table_info('dataset_snapshot')")) {
                while (rows.next()) {
                    columns.add(rows.getString(1));
                }
            }
            List<String> values = columns.stream().map(c -> switch (c) {
                case "snapshot_id" -> "NULL";
                case "snapshot_ref" -> "?";
                case "input_sha256" -> "?";
                default -> c;
            }).toList();
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO dataset_snapshot ("
                    + String.join(", ", columns) + ") SELECT " + String.join(", ", values)
                    + " FROM dataset_snapshot WHERE snapshot_ref = ?")) {
                insert.setString(1, newReference);
                insert.setString(2, newDigest);
                insert.setString(3, reference);
                assertThat(insert.executeUpdate()).isEqualTo(1);
            }
        }
    }

    @Test
    void metadataOfARegisteredSynthesisSnapshot() throws IOException {
        Path input = SynthesisFixture.base().buildIn(Files.createDirectory(dir.resolve("data")));
        assertThat(run(IMPORT, ADAPTER, "synthesis", DATASET, DEMO, INPUT, input, WORKSPACE, ws, "--edition",
                "test-1").exit()).isZero();

        Run run = run(COVERAGE, DATASET, DEMO, WORKSPACE, ws, JSON);

        assertThat(run.exit()).isZero();
        JsonNode json = run.json();
        JsonNode snapshot = json.get("snapshot");
        assertThat(json.get("basis").stringValue()).isEqualTo("SUPPLIED");
        assertThat(snapshot.get("inputSha256").stringValue()).hasSize(64);
        assertThat(snapshot.get("inputSize").longValue()).isEqualTo(Files.size(input));
        assertThat(snapshot.get("inputFileName").stringValue()).isEqualTo(SynthesisFixture.FILE_NAME);
        assertThat(snapshot.get("adapter").stringValue()).isEqualTo("synthesis");
        assertThat(snapshot.get("adapterVersion").intValue()).isEqualTo(1);
        assertThat(snapshot.get("structureKind").stringValue()).isEqualTo("EXPLICIT_PARENT");
        assertThat(snapshot.get("sourceLanguage").stringValue()).isEqualTo("en");
        assertThat(snapshot.get("edition").stringValue()).isEqualTo("test-1");
        assertThat(snapshot.get("licenseEvidence").stringValue()).isEqualTo("unknown");
        assertThat(snapshot.get("rows").longValue()).isEqualTo(16);
        assertThat(json.get("scopes")).extracting(s -> s.get("scope").stringValue())
                .containsExactly("MAIN", "CHAPTER:1", "CHAPTER:43", "TOTAL");
        assertThat(json.get("scopes").get(0).get("remedyLinkedRows").longValue()).isEqualTo(2);
    }

    @Test
    void absoluteInputPathIsNotStored() throws IOException {
        Path home = Files.createDirectories(dir.resolve("home/someone/private"));
        Path input = Files.copy(EXAMPLE, home.resolve("rubrics.jsonl"));

        Run imported = importJsonl(TREE, input.toAbsolutePath(), JSON);
        Run coverage = run(COVERAGE, DATASET, TREE, WORKSPACE, ws, JSON);

        String directory = home.toAbsolutePath().toString();
        assertThat(imported.out()).contains("rubrics.jsonl").doesNotContain(directory, "someone");
        assertThat(coverage.out()).contains("rubrics.jsonl").doesNotContain(directory, "someone");
        assertThat(new String(Files.readAllBytes(database()), StandardCharsets.ISO_8859_1)).doesNotContain("someone");
    }

    @Test
    void defaultRightsAreReportedAsNotPermitted() {
        Run run = importJsonl(TREE, EXAMPLE);

        assertThat(run.exit()).isZero();
        assertThat(run.out()).contains("Imported snapshot synthetic-tree:jsonl:1:",
                "Rights: external processing UNKNOWN (not permitted), cross dataset reuse UNKNOWN (not permitted),"
                        + " redistribution UNKNOWN (not permitted)");
    }

    @Test
    void oneRightsDecisionGranted() {
        JsonNode rights = importJsonl(TREE, EXAMPLE, RIGHTS, "external-processing=permitted", JSON).json()
                .get("snapshot").get("rights");

        assertThat(rights.get("externalProcessing").get("decision").stringValue()).isEqualTo("PERMITTED");
        assertThat(rights.get("externalProcessing").get("permitted").booleanValue()).isTrue();
        assertThat(rights.get("crossDatasetReuse").get("decision").stringValue()).isEqualTo("UNKNOWN");
        assertThat(rights.get("redistribution").get("decision").stringValue()).isEqualTo("UNKNOWN");
    }

    @Test
    void malformedRightsOptionIsUsageError() {
        Run run = importJsonl(TREE, EXAMPLE, RIGHTS, "resale=yes");

        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("rights");
        assertThat(ws).doesNotExist();
    }

    @Test
    void repeatedIdenticalImportReportsTheExistingSnapshot() throws SQLException {
        String reference = importJsonl(TREE, EXAMPLE, JSON).json().get("reference").stringValue();

        Run again = importJsonl(TREE, EXAMPLE, JSON);

        assertThat(again.exit()).isZero();
        assertThat(again.json().get("status").stringValue()).isEqualTo("ALREADY_REGISTERED");
        assertThat(again.json().get("reference").stringValue()).isEqualTo(reference);
        assertThat(importJsonl(TREE, EXAMPLE).out()).startsWith("Already registered snapshot " + reference);
        assertThat(TestImports.rows(ws, "SELECT count(*) FROM dataset_snapshot")).containsExactly("1");
    }

    @Test
    void repeatedImportWithDifferentRightsIsRejected() throws SQLException {
        importJsonl(TREE, EXAMPLE);

        Run run = importJsonl(TREE, EXAMPLE, RIGHTS, "redistribution=permitted");

        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("registered metadata cannot be changed by re-import");
        assertThat(TestImports.rows(ws, "SELECT rights_redistribution FROM dataset_snapshot"))
                .containsExactly("UNKNOWN");
    }

    // workspace-storage

    @Test
    void readingAMissingWorkspaceExitsThreeAndCreatesNothing() {
        Path missing = dir.resolve("missing");

        Run run = run(COVERAGE, DATASET, DEMO, WORKSPACE, missing);

        assertThat(run.exit()).isEqualTo(3);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("no workspace was found at");
        assertThat(missing).doesNotExist();
    }

    @Test
    void alteredMigrationHistoryExitsThreeWithoutChange() throws SQLException, IOException {
        importJsonl(TREE, EXAMPLE);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database());
                Statement statement = connection.createStatement()) {
            statement.execute("UPDATE schema_migration SET sha256 = 'altered' WHERE version = 1");
        }
        byte[] before = Files.readAllBytes(database());

        Run coverage = run(COVERAGE, DATASET, TREE, WORKSPACE, ws);
        Run imported = importJsonl(DEMO, FIXTURE);

        assertThat(coverage.exit()).isEqualTo(3);
        assertThat(coverage.err()).contains("migration 1");
        assertThat(imported.exit()).isEqualTo(3);
        assertThat(imported.out()).isEmpty();
        assertThat(Files.readAllBytes(database())).isEqualTo(before);
    }

    @Test
    void workspaceFromANewerVersionExitsThree() throws SQLException, IOException {
        importJsonl(TREE, EXAMPLE);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database());
                Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO schema_migration SELECT 99, 'V099__future.sql', sha256, applied_at"
                    + " FROM schema_migration WHERE version = 1");
        }
        byte[] before = Files.readAllBytes(database());

        Run run = run(COVERAGE, DATASET, TREE, WORKSPACE, ws);

        assertThat(run.exit()).isEqualTo(3);
        assertThat(run.err()).contains("requires a newer application version");
        assertThat(Files.readAllBytes(database())).isEqualTo(before);
    }

    @Test
    void heldLockRefusesImportButAllowsCoverage() {
        importJsonl(TREE, EXAMPLE);
        LocalWorkspaceGuard guard = new LocalWorkspaceGuard();

        try (WorkspaceLock lock = guard.lock(ws)) {
            assertThat(lock).isNotNull();
            assertRejected(importJsonl(DEMO, FIXTURE), 3, "the workspace is in use by another process");
            Run coverage = run(COVERAGE, DATASET, TREE, WORKSPACE, ws);
            assertThat(coverage.exit()).isZero();
            assertThat(coverage.out()).contains("Snapshot: synthetic-tree:jsonl:1:");
        }
    }

    @Test
    void workspaceAliasingTheInputIsUsageError() throws IOException {
        Path input = Files.copy(EXAMPLE, dir.resolve("rubrics.jsonl"));
        Files.createDirectories(ws);
        Files.createSymbolicLink(database(), input);
        byte[] before = Files.readAllBytes(input);

        Run run = importJsonl(TREE, input);

        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("alias");
        assertThat(Files.readAllBytes(input)).isEqualTo(before);
    }

    @Test
    void linkedTemporaryDirectoryIsUnsafe() throws IOException {
        Path elsewhere = Files.createDirectory(dir.resolve("elsewhere"));
        Files.createDirectories(ws);
        Files.createSymbolicLink(ws.resolve("tmp"), elsewhere);

        Run run = importJsonl(TREE, EXAMPLE);

        assertRejected(run, 3, "the workspace layout is unsafe");
        assertThat(listing(elsewhere)).containsExactly("");
    }

    // coverage-reporting

    @Test
    void repeatedJsonReportIsByteIdentical() {
        importJsonl(DEMO, FIXTURE);

        Run first = run(COVERAGE, DATASET, DEMO, WORKSPACE, ws, JSON);
        Run second = run(COVERAGE, DATASET, DEMO, WORKSPACE, ws, JSON);

        assertThat(first.exit()).isZero();
        assertThat(first.err()).isEmpty();
        assertThat(second.err()).isEmpty();
        assertThat(second.out()).isEqualTo(first.out());
        JsonNode scope = first.json().get("scopes").get(0);
        assertThat(scope.get("scope").stringValue()).isEqualTo("ALL");
        assertThat(scope.get("remedyLinkedRows").isNull()).isTrue();
    }
}
