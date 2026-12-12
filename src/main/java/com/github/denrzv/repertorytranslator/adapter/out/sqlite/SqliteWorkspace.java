package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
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

    private final MigrationRunner migrations;

    public SqliteWorkspace(Clock clock) {
        this.migrations = new MigrationRunner(Migration.bundled(), clock);
    }

    /** Opens or creates the workspace database for writing and applies pending migrations. */
    public Connection openForWrite(Path workspace) {
        Connection connection = null;
        try {
            connection = DriverManager.getConnection(uri(workspace.resolve(DATABASE), "mode=rwc"));
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON");
                statement.execute("PRAGMA busy_timeout = 5000");
                statement.execute("PRAGMA journal_mode = DELETE");
                statement.execute("PRAGMA synchronous = FULL");
            }
            migrations.migrate(connection);
            return connection;
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new WorkspaceRejected("cannot open the workspace database", e);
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
            throw new WorkspaceRejected("cannot open the workspace database", e);
        } catch (RuntimeException e) {
            closeQuietly(connection);
            throw e;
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
