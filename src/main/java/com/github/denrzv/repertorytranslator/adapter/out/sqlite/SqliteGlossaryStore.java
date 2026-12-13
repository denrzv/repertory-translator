package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.glossary.GlossaryStore;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

/**
 * Glossary versions, entries and retirements (design D6). Entries and retirements are never updated or deleted;
 * each write inserts the next version and its row in one short transaction. Read-only use needs no clock.
 */
final class SqliteGlossaryStore implements GlossaryStore {

    private static final String ENTRIES = "SELECT e.entry_id, e.source_language, e.target_language, e.source_term,"
            + " e.target_term, e.dataset_id, e.chapter_context, e.note, e.approved_in_version,"
            + " r.retired_in_version, r.reason FROM glossary_entry e"
            + " LEFT JOIN glossary_retirement r ON r.entry_id = e.entry_id AND r.retired_in_version <= ?1"
            + " WHERE e.approved_in_version <= ?1 ORDER BY e.approved_in_version";

    private final Connection connection;
    private final Clock clock;
    private final SqliteSnapshotStore snapshots;

    /** A writing store on the locked connection. */
    SqliteGlossaryStore(Connection connection, Clock clock) {
        this.connection = connection;
        this.clock = clock;
        this.snapshots = new SqliteSnapshotStore(connection, clock);
    }

    /** A read-only store. */
    SqliteGlossaryStore(Connection connection) {
        this.connection = connection;
        this.clock = null;
        this.snapshots = null;
    }

    @Override
    public int recoverAbandonedWork() {
        return snapshots.removeAbandonedStaging();
    }

    @Override
    public int currentVersion() {
        try {
            int version = currentVersion(connection);
            endRead();
            return version;
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read the glossary version", e);
        }
    }

    @Override
    public List<GlossaryEntry> entries(int version) {
        try {
            List<GlossaryEntry> entries = entries(connection, version);
            endRead();
            return entries;
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read glossary entries", e);
        }
    }

    /** The current version on {@code connection}, without ending its transaction. */
    static int currentVersion(Connection connection) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement("SELECT COALESCE(MAX(version), 0) FROM glossary_version");
                ResultSet r = s.executeQuery()) {
            return r.next() ? r.getInt(1) : 0;
        }
    }

    /** The entries at {@code version} on {@code connection}, without ending its transaction. */
    static List<GlossaryEntry> entries(Connection connection, int version) throws SQLException {
        List<GlossaryEntry> entries = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(ENTRIES)) {
            s.setInt(1, version);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    int retiredColumn = r.getInt(10);
                    Integer retired = r.wasNull() ? null : retiredColumn;
                    entries.add(new GlossaryEntry(r.getString(1), r.getString(2), r.getString(3), r.getString(4),
                            r.getString(5), r.getString(6), r.getString(7), r.getString(8), r.getInt(9),
                            retired, r.getString(11)));
                }
            }
        }
        return entries;
    }

    @Override
    public GlossaryEntry approve(NewEntry entry) {
        try {
            int version = nextVersion("APPROVE");
            String id = "g" + version;
            try (PreparedStatement s = connection.prepareStatement("INSERT INTO glossary_entry (entry_id,"
                    + " source_language, target_language, source_term, source_term_key, target_term, dataset_id,"
                    + " chapter_context, chapter_context_key, note, approved_in_version)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                s.setString(1, id);
                s.setString(2, entry.sourceLanguage());
                s.setString(3, entry.targetLanguage());
                s.setString(4, entry.sourceTerm());
                s.setString(5, GlossaryEntry.termKey(entry.sourceTerm()));
                s.setString(6, entry.targetTerm());
                setNullable(s, 7, entry.dataset());
                setNullable(s, 8, entry.chapterContext());
                setNullable(s, 9, GlossaryEntry.contextKey(entry.chapterContext()));
                setNullable(s, 10, entry.note());
                s.setInt(11, version);
                s.executeUpdate();
            }
            connection.commit();
            return new GlossaryEntry(id, entry.sourceLanguage(), entry.targetLanguage(), entry.sourceTerm(),
                    entry.targetTerm(), entry.dataset(), entry.chapterContext(), entry.note(), version, null, null);
        } catch (SQLException e) {
            rollbackQuietly();
            throw new IllegalStateException("cannot record the glossary entry", e);
        }
    }

    @Override
    public int retire(String entryId, String reason) {
        try {
            int version = nextVersion("RETIRE");
            try (PreparedStatement s = connection.prepareStatement("INSERT INTO glossary_retirement (entry_id,"
                    + " retired_in_version, reason) VALUES (?, ?, ?)")) {
                s.setString(1, entryId);
                s.setInt(2, version);
                s.setString(3, reason);
                s.executeUpdate();
            }
            connection.commit();
            return version;
        } catch (SQLException e) {
            rollbackQuietly();
            throw new IllegalStateException("cannot retire the glossary entry", e);
        }
    }

    @Override
    public void close() {
        rollbackQuietly();
        SqliteWorkspace.closeQuietly(connection);
    }

    private int nextVersion(String kind) throws SQLException {
        int version;
        try (PreparedStatement s = connection.prepareStatement("SELECT COALESCE(MAX(version), 0) + 1"
                + " FROM glossary_version"); ResultSet r = s.executeQuery()) {
            r.next();
            version = r.getInt(1);
        }
        try (PreparedStatement s = connection.prepareStatement("INSERT INTO glossary_version (version, kind,"
                + " created_at) VALUES (?, ?, ?)")) {
            s.setInt(1, version);
            s.setString(2, kind);
            s.setString(3, clock.instant().toString());
            s.executeUpdate();
        }
        return version;
    }

    private static void setNullable(PreparedStatement s, int index, String value) throws SQLException {
        if (value == null) {
            s.setNull(index, Types.VARCHAR);
        } else {
            s.setString(index, value);
        }
    }

    private void endRead() throws SQLException {
        if (!connection.getAutoCommit()) {
            connection.commit();
        }
    }

    private void rollbackQuietly() {
        try {
            if (!connection.getAutoCommit()) {
                connection.rollback();
            }
        } catch (SQLException ignored) {
            // The original failure is reported instead.
        }
    }
}
