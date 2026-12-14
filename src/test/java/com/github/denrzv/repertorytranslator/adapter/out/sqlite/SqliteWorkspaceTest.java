package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteWorkspaceTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path workspace;

    private final SqliteWorkspace sqlite = new SqliteWorkspace(CLOCK);

    private static List<String> strings(Connection connection, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                values.add(rows.getString(1));
            }
        }
        return values;
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = sqlite.openForWrite(workspace); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @Test
    void newWorkspaceIsMigratedWithAllBundledMigrations() throws SQLException {
        try (Connection connection = sqlite.openForWrite(workspace)) {
            assertThat(strings(connection, "SELECT name FROM sqlite_schema WHERE type = 'table'"
                    + " AND name NOT LIKE 'sqlite_%' ORDER BY name"))
                    .containsExactly("accounting_event", "active_translation", "budget_ledger_projection", "budget_reservation", "dataset",
                            "dataset_snapshot", "effective_input", "glossary_entry", "glossary_resolution",
                            "glossary_retirement", "glossary_version", "import_anomaly", "memory_evidence",
                            "memory_evidence_assessment", "memory_evidence_decision", "memory_evidence_invalidation",
                            "memory_evidence_key", "memory_evidence_policy", "memory_revision", "plan_item",
                            "rubric_path", "schema_migration", "source_chapter", "source_reference_record",
                            "source_remedy_link", "source_rubric", "translation_attempt", "translation_candidate",
                            "translation_plan", "translation_run", "translation_unit", "usage_event", "work_item");
            assertThat(strings(connection, "PRAGMA foreign_key_check")).isEmpty();
            assertThat(strings(connection, "SELECT version || ':' || name || ':' || length(sha256) FROM schema_migration"))
                    .containsExactly("1:source_import:64", "2:translation_memory:64", "3:memory_invalidation:64",
                            "4:translation_planning:64", "5:execution:64", "6:execution_indexes:64");
            assertThat(strings(connection, "PRAGMA foreign_keys")).containsExactly("1");
            assertThat(strings(connection, "PRAGMA journal_mode")).containsExactly("delete");
        }
    }

    @Test
    void reopeningCurrentWorkspaceAppliesNothing() throws SQLException, IOException {
        sqlite.openForWrite(workspace).close();
        byte[] before = Files.readAllBytes(workspace.resolve(SqliteWorkspace.DATABASE));

        try (Connection connection = new SqliteWorkspace(Clock.offset(CLOCK, java.time.Duration.ofDays(1)))
                .openForWrite(workspace)) {
            assertThat(strings(connection, "SELECT applied_at FROM schema_migration"))
                    .containsOnly("2026-12-12T10:00:00Z");
        }
        assertThat(Files.readAllBytes(workspace.resolve(SqliteWorkspace.DATABASE))).isEqualTo(before);
    }

    @Test
    void alteredChecksumIsRejectedWithoutChangingTheFile() throws SQLException, IOException {
        execute("UPDATE schema_migration SET sha256 = '" + "0".repeat(64) + "' WHERE version = 1");
        byte[] before = Files.readAllBytes(workspace.resolve(SqliteWorkspace.DATABASE));

        assertThatThrownBy(() -> sqlite.openForWrite(workspace)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("migration 1");
        assertThatThrownBy(() -> sqlite.openForRead(workspace)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("migration 1");
        assertThat(Files.readAllBytes(workspace.resolve(SqliteWorkspace.DATABASE))).isEqualTo(before);
    }

    @Test
    void workspaceFromNewerVersionIsRejectedWithoutChangingTheFile() throws SQLException, IOException {
        execute("INSERT INTO schema_migration VALUES (999, 'future', 'x', '2030-01-01T00:00:00Z')");
        byte[] before = Files.readAllBytes(workspace.resolve(SqliteWorkspace.DATABASE));

        assertThatThrownBy(() -> sqlite.openForWrite(workspace)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("newer application version");
        assertThat(Files.readAllBytes(workspace.resolve(SqliteWorkspace.DATABASE))).isEqualTo(before);
    }

    @Test
    void orphanRowIsRejectedByTheStore() {
        assertThatThrownBy(() -> execute("INSERT INTO source_rubric (snapshot_id, row_key, source_position, native_id,"
                + " source_text, scope, raw_json) VALUES (42, 'a', 1, 1, 'x', 'ALL', '{}')"))
                .isInstanceOf(SQLException.class).hasMessageContaining("FOREIGN KEY");
    }

    @Test
    void parentOutsideTheSnapshotIsRejected() throws SQLException {
        execute("INSERT INTO dataset VALUES ('demo')");
        for (int id = 1; id <= 2; id++) {
            execute("INSERT INTO dataset_snapshot (snapshot_id, snapshot_ref, dataset_id, input_sha256, input_size,"
                    + " input_file_name, adapter_id, adapter_version, edition, license_evidence,"
                    + " rights_external_processing, rights_cross_dataset_reuse, rights_redistribution, status,"
                    + " imported_at) VALUES (" + id + ", 'demo:jsonl:1:" + Integer.toString(id).repeat(64)
                    + "', 'demo', '" + Integer.toString(id).repeat(64) + "', 1, 'f', 'jsonl', 1, 'unknown', 'unknown',"
                    + " 'UNKNOWN', 'UNKNOWN', 'UNKNOWN', 'STAGING', 'now')");
            execute("INSERT INTO source_rubric (snapshot_id, row_key, source_position, native_id, source_text, scope,"
                    + " raw_json) VALUES (" + id + ", 'r" + id + "', 1, 1, 'x', 'ALL', '{}')");
        }

        assertThatThrownBy(() -> execute("INSERT INTO rubric_path (snapshot_id, row_key, kind, parent_row_key, depth,"
                + " ancestors_json, path_digest, eligibility, quarantine_reasons_json)"
                + " VALUES (2, 'r2', 'RESOLVED', 'r1', 1, '[\"r1\"]', 'd', 'ELIGIBLE', '[]')"))
                .isInstanceOf(SQLException.class).hasMessageContaining("FOREIGN KEY");
    }

    @Test
    void readingMissingWorkspaceCreatesNothing() {
        Path missing = workspace.resolve("missing");

        assertThatThrownBy(() -> sqlite.openForRead(missing)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("no workspace was found");
        assertThat(missing).doesNotExist();
    }

    @Test
    void readingWorkspaceWithPendingMigrationIsRefused() throws IOException {
        Path database = Files.createFile(workspace.resolve(SqliteWorkspace.DATABASE));

        assertThatThrownBy(() -> sqlite.openForRead(workspace)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("run an import");
        assertThat(database).isEmptyFile();
        try (var listing = Files.list(workspace)) {
            assertThat(listing.map(p -> p.getFileName().toString())).containsExactly(SqliteWorkspace.DATABASE);
        }
    }

    @Test
    void foreignDatabaseIsNotAWorkspace() throws SQLException {
        try (Connection connection = java.sql.DriverManager.getConnection(
                SqliteWorkspace.uri(workspace.resolve(SqliteWorkspace.DATABASE), "mode=rwc"));
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE other (x)");
        }

        assertThatThrownBy(() -> sqlite.openForWrite(workspace)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("not a repertory workspace");
    }

    /** Runs statements on a raw connection that applies no application pragmas. */
    private Connection raw() throws SQLException {
        return java.sql.DriverManager.getConnection(SqliteWorkspace.uri(workspace.resolve(SqliteWorkspace.DATABASE),
                "mode=rw"));
    }

    private void rawExecute(String... sql) throws SQLException {
        try (Connection connection = raw(); Statement statement = connection.createStatement()) {
            for (String each : sql) {
                statement.execute(each);
            }
        }
    }

    /** The name and bytes of every file in the workspace directory. */
    private java.util.Map<String, String> directoryState() throws IOException {
        java.util.Map<String, String> state = new java.util.TreeMap<>();
        try (var listing = Files.list(workspace)) {
            for (Path file : listing.toList()) {
                state.put(file.getFileName().toString(),
                        java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                                .digest(Files.readAllBytes(file))));
            }
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        return state;
    }

    /** Byte 18 and 19 of the SQLite header are 2 in WAL mode and 1 in rollback-journal mode. */
    private int fileFormatVersion() throws IOException {
        return Files.readAllBytes(workspace.resolve(SqliteWorkspace.DATABASE))[18];
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
        "UPDATE schema_migration SET sha256 = '0000000000000000000000000000000000000000000000000000000000000000'",
        "INSERT INTO schema_migration VALUES (999, 'future', 'x', '2030-01-01T00:00:00Z')"
    })
    void incompatibleWorkspaceInWalModeIsRejectedUnchanged(String alteration) throws SQLException, IOException {
        sqlite.openForWrite(workspace).close();
        rawExecute("PRAGMA journal_mode = WAL", alteration);
        assertThat(fileFormatVersion()).isEqualTo(2);
        var before = directoryState();
        assertThat(before).containsOnlyKeys(SqliteWorkspace.DATABASE);

        assertThatThrownBy(() -> sqlite.openForWrite(workspace)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("migration");

        assertThat(directoryState()).isEqualTo(before);
        assertThat(fileFormatVersion()).isEqualTo(2);
    }

    @Test
    void workspaceWithPendingWriteAheadLogIsRejectedUnchanged() throws SQLException, IOException {
        sqlite.openForWrite(workspace).close();
        try (Connection holder = raw(); Statement statement = holder.createStatement()) {
            statement.execute("PRAGMA journal_mode = WAL");
            statement.execute("PRAGMA wal_autocheckpoint = 0");
            statement.execute("UPDATE schema_migration SET sha256 = '" + "0".repeat(64) + "'");
            var before = directoryState();
            assertThat(before).containsKey(SqliteWorkspace.DATABASE + "-wal");

            assertThatThrownBy(() -> sqlite.openForWrite(workspace)).isInstanceOf(WorkspaceRejected.class)
                    .hasMessageContaining("write-ahead log");

            assertThat(directoryState()).isEqualTo(before);
        }
    }

    @Test
    void compatibleWorkspaceInWalModeIsAcceptedAndReturnsToRollbackJournal() throws SQLException {
        sqlite.openForWrite(workspace).close();
        rawExecute("PRAGMA journal_mode = WAL");

        try (Connection connection = sqlite.openForWrite(workspace)) {
            assertThat(strings(connection, "PRAGMA journal_mode")).containsExactly("delete");
            assertThat(strings(connection, "SELECT version FROM schema_migration")).containsExactly("1", "2",
                    "3", "4", "5", "6");
        }
    }

    @Test
    void readConnectionEnforcesForeignKeys() throws SQLException {
        sqlite.openForWrite(workspace).close();

        try (Connection connection = sqlite.openForRead(workspace)) {
            assertThat(strings(connection, "PRAGMA foreign_keys")).containsExactly("1");
        }
    }

    /** Writes a rollback journal that is not hot: empty, or with a zeroed header. */
    private void staleJournal(boolean empty) throws IOException {
        Files.write(workspace.resolve(SqliteWorkspace.DATABASE + "-journal"), empty ? new byte[0] : new byte[512]);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void incompatibleWalWorkspaceWithStaleJournalIsRejectedUnchanged(boolean emptyJournal)
            throws SQLException, IOException {
        sqlite.openForWrite(workspace).close();
        rawExecute("PRAGMA journal_mode = WAL",
                "UPDATE schema_migration SET sha256 = '" + "0".repeat(64) + "'");
        staleJournal(emptyJournal);
        var before = directoryState();

        assertThatThrownBy(() -> sqlite.openForWrite(workspace)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("migration 1");

        assertThat(directoryState()).isEqualTo(before);
        assertThat(fileFormatVersion()).isEqualTo(2);
    }

    @Test
    void readingWalModeWorkspaceIsRejectedAndCreatesNothing() throws SQLException, IOException {
        sqlite.openForWrite(workspace).close();
        rawExecute("PRAGMA journal_mode = WAL");
        var before = directoryState();

        assertThatThrownBy(() -> sqlite.openForRead(workspace)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("WAL journal mode");

        assertThat(directoryState()).isEqualTo(before);
        assertThat(fileFormatVersion()).isEqualTo(2);
    }

    @Test
    void readingIncompatibleWalModeWorkspaceIsRejectedAndCreatesNothing() throws SQLException, IOException {
        sqlite.openForWrite(workspace).close();
        rawExecute("PRAGMA journal_mode = WAL",
                "INSERT INTO schema_migration VALUES (999, 'future', 'x', '2030-01-01T00:00:00Z')");
        var before = directoryState();

        assertThatThrownBy(() -> sqlite.openForRead(workspace)).isInstanceOf(WorkspaceRejected.class);

        assertThat(directoryState()).isEqualTo(before);
    }

    @Test
    void readingWorkspaceWithPendingWriteAheadLogIsRejectedUnchanged() throws SQLException, IOException {
        sqlite.openForWrite(workspace).close();
        try (Connection holder = raw(); Statement statement = holder.createStatement()) {
            statement.execute("PRAGMA journal_mode = WAL");
            statement.execute("PRAGMA wal_autocheckpoint = 0");
            statement.execute("INSERT INTO dataset VALUES ('demo')");
            var before = directoryState();

            assertThatThrownBy(() -> sqlite.openForRead(workspace)).isInstanceOf(WorkspaceRejected.class)
                    .hasMessageContaining("write-ahead log");

            assertThat(directoryState()).isEqualTo(before);
        }
    }

    @Test
    void readingDuringAnUncommittedWriteSeesOnlyCommittedRows() throws SQLException {
        sqlite.openForWrite(workspace).close();
        try (Connection writer = sqlite.openForWrite(workspace); Statement statement = writer.createStatement()) {
            writer.setAutoCommit(false);
            statement.execute("INSERT INTO dataset VALUES ('demo')");
            assertThat(workspace.resolve(SqliteWorkspace.DATABASE + "-journal")).exists();

            try (Connection reader = sqlite.openForRead(workspace)) {
                assertThat(strings(reader, "SELECT count(*) FROM dataset")).containsExactly("0");
            }
            writer.rollback();
        }
    }

    /**
     * Copies the database and its journal while a transaction that has spilled pages into the main file is still
     * open, which is the on-disk state a crash leaves behind: a hot journal.
     */
    private Path crashedCopy(String committedChange) throws SQLException, IOException {
        sqlite.openForWrite(workspace).close();
        if (committedChange != null) {
            rawExecute(committedChange);
        }
        Path crashed = Files.createDirectory(workspace.resolve("crashed"));
        try (Connection writer = raw(); Statement statement = writer.createStatement()) {
            statement.execute("PRAGMA cache_size = 1");
            writer.setAutoCommit(false);
            statement.execute("INSERT INTO dataset WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n"
                    + " WHERE i < 5000) SELECT 'd' || i || '" + "x".repeat(200) + "' FROM n");
            for (String name : List.of(SqliteWorkspace.DATABASE, SqliteWorkspace.DATABASE + "-journal")) {
                Files.copy(workspace.resolve(name), crashed.resolve(name));
            }
            writer.rollback();
        }
        assertThat(SqliteWorkspace.isPossiblyHotJournal(crashed.resolve(SqliteWorkspace.DATABASE + "-journal")))
                .isTrue();
        return crashed;
    }

    @Test
    void hotJournalLeftByACrashIsRolledBackAndTheWorkspaceOpens() throws SQLException, IOException {
        Path crashed = crashedCopy(null);

        try (Connection connection = sqlite.openForWrite(crashed)) {
            assertThat(strings(connection, "SELECT count(*) FROM dataset")).containsExactly("0");
            assertThat(strings(connection, "PRAGMA integrity_check")).containsExactly("ok");
        }
        assertThat(crashed.resolve(SqliteWorkspace.DATABASE + "-journal")).doesNotExist();
    }

    @Test
    void hotJournalWithAlteredHistoryIsRejectedAfterRecovery() throws SQLException, IOException {
        Path crashed = crashedCopy("UPDATE schema_migration SET sha256 = '" + "0".repeat(64) + "'");

        assertThatThrownBy(() -> sqlite.openForWrite(crashed)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("migration 1");
    }
}
