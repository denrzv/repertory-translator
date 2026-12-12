package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;

/**
 * Opens {@code workspace.sqlite} (design D5). Writing connections create the file and migrate it, and are opened
 * only under the workspace lock. Reading connections never create anything and refuse pending migrations.
 */
public final class SqliteWorkspace {

    static final String DATABASE = "workspace.sqlite";
    static final String WAL_SUFFIX = "-wal";
    private static final String FOREIGN_KEYS_ON = "PRAGMA foreign_keys = ON";
    private static final String CANNOT_OPEN = "cannot open the workspace database";

    private final MigrationRunner migrations;

    public SqliteWorkspace(Clock clock) {
        this.migrations = new MigrationRunner(Migration.bundled(), clock);
    }

    /**
     * Opens or creates the workspace database for writing and applies pending migrations. An existing database is
     * first checked by {@link #preflight(Path)}, so an incompatible or altered workspace is rejected before the
     * writing connection exists, and therefore before any pragma or journal change can touch it.
     */
    public Connection openForWrite(Path workspace) {
        Path database = workspace.resolve(DATABASE);
        preflight(database);
        Connection connection = null;
        try {
            connection = DriverManager.getConnection(uri(database, "mode=rwc"));
            try (Statement statement = connection.createStatement()) {
                statement.execute(FOREIGN_KEYS_ON);
                statement.execute("PRAGMA busy_timeout = 5000");
                statement.execute("PRAGMA journal_mode = DELETE");
                statement.execute("PRAGMA synchronous = FULL");
            }
            migrations.migrate(connection);
            return connection;
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new WorkspaceRejected(CANNOT_OPEN, e);
        } catch (RuntimeException e) {
            closeQuietly(connection);
            throw e;
        }
    }

    /** Opens an existing, fully migrated workspace database read-only. */
    public Connection openForRead(Path workspace) {
        Path database = workspace.resolve(DATABASE);
        if (!Files.isRegularFile(database, LinkOption.NOFOLLOW_LINKS)) {
            throw new WorkspaceRejected("no workspace was found at " + workspace);
        }
        Connection connection = null;
        try {
            connection = DriverManager.getConnection(uri(database, "mode=ro"));
            try (Statement statement = connection.createStatement()) {
                statement.execute(FOREIGN_KEYS_ON);
                statement.execute("PRAGMA query_only = ON");
                statement.execute("PRAGMA busy_timeout = 5000");
            }
            List<Migration> pending = migrations.pending(connection);
            if (!pending.isEmpty()) {
                throw new WorkspaceRejected("the workspace needs migration " + pending.getFirst().version()
                        + "; run an import to migrate it");
            }
            return connection;
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new WorkspaceRejected(CANNOT_OPEN, e);
        } catch (RuntimeException e) {
            closeQuietly(connection);
            throw e;
        }
    }

    /**
     * Checks the migration history of an existing database without changing it (design D5): no lock, journal,
     * sidecar or pragma change. A {@code -wal} file beside the database means committed content may live outside
     * the main file, which this application never produces, so the workspace is rejected rather than
     * checkpointed. Otherwise the main file holds the whole committed state and is read with
     * {@code immutable=1}. A missing or empty database has no history to check. A hot rollback journal
     * ({@code -journal}) left by an interrupted write is the one exception: the main file may then hold a partial
     * transaction, so the check is left to the writing connection, whose only change before it is SQLite's own
     * rollback to the last committed state.
     */
    private void preflight(Path database) {
        if (Files.exists(database.resolveSibling(DATABASE + WAL_SUFFIX), LinkOption.NOFOLLOW_LINKS)) {
            throw new WorkspaceRejected("the workspace database has a write-ahead log (" + DATABASE + WAL_SUFFIX
                    + "), which this application never creates; it was left unchanged");
        }
        try {
            if (!Files.isRegularFile(database, LinkOption.NOFOLLOW_LINKS) || Files.size(database) == 0
                    || Files.exists(database.resolveSibling(DATABASE + "-journal"), LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
        } catch (IOException e) {
            throw new WorkspaceRejected(CANNOT_OPEN, e);
        }
        try (Connection connection = DriverManager.getConnection(uri(database, "mode=ro&immutable=1"))) {
            try (Statement statement = connection.createStatement()) {
                statement.execute(FOREIGN_KEYS_ON);
                statement.execute("PRAGMA query_only = ON");
            }
            migrations.pending(connection);
        } catch (SQLException e) {
            throw new WorkspaceRejected(CANNOT_OPEN, e);
        }
    }

    /** Returns a JDBC URI filename for {@code file} with the given query parameters. */
    static String uri(Path file, String query) {
        return "jdbc:sqlite:" + file.toAbsolutePath().toUri().toString().replaceFirst("^file:///", "file:/") + "?"
                + query;
    }

    static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // The original failure is reported instead.
        }
    }
}
