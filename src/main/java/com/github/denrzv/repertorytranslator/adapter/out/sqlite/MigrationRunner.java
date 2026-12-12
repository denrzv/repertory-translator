package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Verifies the recorded migration history against the bundled scripts before any write, then applies pending
 * migrations, each in its own transaction (design D5).
 */
final class MigrationRunner {

    private static final String CREATE_HISTORY = """
            CREATE TABLE IF NOT EXISTS schema_migration (
                version INTEGER PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                sha256 TEXT NOT NULL,
                applied_at TEXT NOT NULL
            )""";

    private final List<Migration> bundled;
    private final Clock clock;

    MigrationRunner(List<Migration> bundled, Clock clock) {
        this.bundled = bundled;
        this.clock = clock;
    }

    /** Returns the bundled migrations not yet applied, after checking the recorded history. */
    List<Migration> pending(Connection connection) throws SQLException {
        Map<Integer, String> recorded = recorded(connection);
        Map<Integer, Migration> byVersion = new HashMap<>();
        bundled.forEach(m -> byVersion.put(m.version(), m));
        for (Map.Entry<Integer, String> entry : recorded.entrySet()) {
            Migration migration = byVersion.get(entry.getKey());
            if (migration == null) {
                throw new WorkspaceRejected("the workspace requires a newer application version: it records migration "
                        + entry.getKey() + ", which this version does not know");
            }
            if (!migration.sha256().equals(entry.getValue())) {
                throw new WorkspaceRejected("the recorded checksum of migration " + entry.getKey()
                        + " does not match the bundled script");
            }
        }
        return bundled.stream().filter(m -> !recorded.containsKey(m.version())).toList();
    }

    /** Verifies the history and applies every pending migration. Call only while holding the workspace lock. */
    void migrate(Connection connection) throws SQLException {
        List<Migration> pending = pending(connection);
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            for (Migration migration : pending) {
                apply(connection, migration);
            }
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private void apply(Connection connection, Migration migration) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(CREATE_HISTORY);
            for (String sql : migration.statements()) {
                statement.execute(sql);
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO schema_migration (version, name, sha256, applied_at) VALUES (?, ?, ?, ?)")) {
                insert.setInt(1, migration.version());
                insert.setString(2, migration.name());
                insert.setString(3, migration.sha256());
                insert.setString(4, clock.instant().toString());
                insert.executeUpdate();
            }
            connection.commit();
        } catch (SQLException | RuntimeException e) {
            connection.rollback();
            throw e;
        }
    }

    private static Map<Integer, String> recorded(Connection connection) throws SQLException {
        Map<Integer, String> recorded = new HashMap<>();
        try (Statement statement = connection.createStatement()) {
            boolean hasHistory;
            boolean hasOtherTables;
            try (ResultSet tables = statement.executeQuery(
                    "SELECT name FROM sqlite_schema WHERE type = 'table' AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\'")) {
                hasHistory = false;
                hasOtherTables = false;
                while (tables.next()) {
                    boolean history = "schema_migration".equals(tables.getString(1));
                    hasHistory |= history;
                    hasOtherTables |= !history;
                }
            }
            if (!hasHistory) {
                if (hasOtherTables) {
                    throw new WorkspaceRejected("workspace.sqlite is not a repertory workspace");
                }
                return recorded;
            }
            try (ResultSet rows = statement.executeQuery("SELECT version, sha256 FROM schema_migration")) {
                while (rows.next()) {
                    recorded.put(rows.getInt(1), rows.getString(2));
                }
            }
        }
        return recorded;
    }
}
