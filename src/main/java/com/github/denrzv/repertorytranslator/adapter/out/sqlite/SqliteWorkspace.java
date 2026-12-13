package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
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
    static final String JOURNAL_SUFFIX = "-journal";
    private static final String CANNOT_OPEN = "cannot open the workspace database";
    private static final String BUSY_TIMEOUT = "PRAGMA busy_timeout = 5000";
    private static final int SQLITE_HEADER = 100;
    private static final int WRITE_VERSION = 18;
    private static final byte[] JOURNAL_MAGIC = {(byte) 0xd9, (byte) 0xd5, 0x05, (byte) 0xf9, 0x20, (byte) 0xa1,
        0x63, (byte) 0xd7};

    private final MigrationRunner migrations;

    public SqliteWorkspace(Clock clock) {
        this.migrations = new MigrationRunner(Migration.bundled(), clock);
    }

    /**
     * Opens or creates the workspace database for writing and applies pending migrations. An existing database is
     * first checked by {@link #preflight(Path)}, so an incompatible or altered workspace is rejected before the
     * writing connection exists. When a possibly hot journal makes that impossible, the writing connection checks
     * the history first, and only then runs the pragmas that can change the file.
     */
    public Connection openForWrite(Path workspace) {
        Path database = workspace.resolve(DATABASE);
        boolean recovery = preflight(database);
        Connection connection = null;
        try {
            connection = DriverManager.getConnection(uri(database, "mode=rwc"));
            try (Statement statement = connection.createStatement()) {
                statement.execute(FOREIGN_KEYS_ON);
                statement.execute(BUSY_TIMEOUT);
            }
            if (recovery) {
                // The first read rolls the hot journal back; the history is checked before any pragma below.
                migrations.pending(connection);
            }
            try (Statement statement = connection.createStatement()) {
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

    /**
     * Opens an existing, fully migrated workspace database read-only, without the lock, so it can run while an
     * import writes. SQLite is never asked to open a database in WAL mode or with a {@code -wal} file, because a
     * read-only open of such a file can create {@code -wal} and {@code -shm} files. Both conditions are read from
     * the file system and the database header only. An immutable open is never used here: the database may be
     * changing under an active import, and rollback-journal locking keeps this read consistent.
     */
    public Connection openForRead(Path workspace) {
        Path database = workspace.resolve(DATABASE);
        if (!Files.isRegularFile(database, LinkOption.NOFOLLOW_LINKS)) {
            throw new WorkspaceRejected("no workspace was found at " + workspace);
        }
        rejectWriteAheadLog(database);
        if (isWalMode(database)) {
            throw new WorkspaceRejected("the workspace database is in WAL journal mode, which this application never"
                    + " sets; run an import to restore it");
        }
        Connection connection = null;
        try {
            connection = DriverManager.getConnection(uri(database, "mode=ro"));
            try (Statement statement = connection.createStatement()) {
                statement.execute(FOREIGN_KEYS_ON);
                statement.execute("PRAGMA query_only = ON");
                statement.execute(BUSY_TIMEOUT);
            }
            List<Migration> pending = migrations.pending(connection);
            if (!pending.isEmpty()) {
                throw new WorkspaceRejected("the workspace needs migration " + pending.getFirst().version()
                        + "; run an import, a memory build or plan create to migrate it");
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
     * Checks the migration history of an existing database under the workspace lock without changing it (design
     * D5): no lock, journal, sidecar or pragma change. A {@code -wal} file is rejected. Otherwise, unless a
     * rollback journal may be hot, the main file holds the whole committed state; no other writer can run under
     * the lock, so it is read with {@code immutable=1}. An empty journal, or one whose header was zeroed, is not
     * hot and does not prevent this. A possibly hot journal means the main file may hold a partial transaction:
     * the method then returns {@code true}, and the writing connection checks the history after SQLite's
     * rollback and before any pragma that can change the file. A database in WAL mode with a possibly hot
     * journal was never written by this application and is rejected unchanged.
     *
     * @return whether the history must be checked by the writing connection after journal recovery
     */
    private boolean preflight(Path database) {
        rejectWriteAheadLog(database);
        try {
            if (!Files.isRegularFile(database, LinkOption.NOFOLLOW_LINKS) || Files.size(database) == 0) {
                return false;
            }
        } catch (IOException e) {
            throw new WorkspaceRejected(CANNOT_OPEN, e);
        }
        if (isPossiblyHotJournal(database.resolveSibling(DATABASE + JOURNAL_SUFFIX))) {
            if (isWalMode(database)) {
                throw new WorkspaceRejected("the workspace database is in WAL journal mode but has a rollback"
                        + " journal; it was left unchanged");
            }
            return true;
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
        return false;
    }

    private static void rejectWriteAheadLog(Path database) {
        if (Files.exists(database.resolveSibling(DATABASE + WAL_SUFFIX), LinkOption.NOFOLLOW_LINKS)) {
            throw new WorkspaceRejected("the workspace database has a write-ahead log (" + DATABASE + WAL_SUFFIX
                    + "), which this application never creates; it was left unchanged");
        }
    }

    /** Bytes 18 and 19 of the SQLite header, the file format versions, are 2 in WAL mode. */
    static boolean isWalMode(Path database) {
        byte[] header = head(database, SQLITE_HEADER);
        return header.length == SQLITE_HEADER && (header[WRITE_VERSION] == 2 || header[WRITE_VERSION + 1] == 2);
    }

    /** A journal can be hot only when it exists and starts with the journal magic number. */
    static boolean isPossiblyHotJournal(Path journal) {
        if (!Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        return java.util.Arrays.equals(head(journal, JOURNAL_MAGIC.length), JOURNAL_MAGIC);
    }

    /** Reads up to {@code length} leading bytes of a file, opened for reading only. */
    private static byte[] head(Path file, int length) {
        try (InputStream in = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            return in.readNBytes(length);
        } catch (IOException e) {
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
