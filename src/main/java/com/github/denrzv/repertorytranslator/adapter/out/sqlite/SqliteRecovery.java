package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

/**
 * Removes the rows of {@code STAGING} memory revisions (design D10) and of {@code STAGING} plans. Every delete joins on the owning revision's
 * staging status inside the deleting statement, so a row of a published revision can never match: a staged
 * assessment or decision for published evidence removes only that row. Deletes run in batches, each committed.
 */
final class SqliteRecovery {

    private static final String STAGING_REVISION = " JOIN memory_revision r ON r.revision_id = %s.revision_id"
            + " WHERE r.status = 'STAGING' AND (?1 IS NULL OR r.revision_id = ?1)";
    private static final List<String> DELETES = List.of(
            batch("memory_evidence_key", "SELECT k.rowid FROM memory_evidence_key k"
                    + " JOIN memory_evidence e ON e.evidence_id = k.evidence_id" + STAGING_REVISION.formatted("e")),
            batch("memory_evidence_assessment", "SELECT a.rowid FROM memory_evidence_assessment a"
                    + STAGING_REVISION.formatted("a")),
            batch("memory_evidence_decision", "SELECT d.rowid FROM memory_evidence_decision d"
                    + STAGING_REVISION.formatted("d")),
            batch("memory_evidence_invalidation", "SELECT i.rowid FROM memory_evidence_invalidation i"
                    + STAGING_REVISION.formatted("i")),
            batch("memory_evidence", "SELECT e.rowid FROM memory_evidence e" + STAGING_REVISION.formatted("e")));

    private SqliteRecovery() {
    }

    private static final String STAGING_PLAN_ITEMS = "DELETE FROM plan_item WHERE rowid IN (SELECT i.rowid"
            + " FROM plan_item i JOIN translation_plan p ON p.plan_id = i.plan_id WHERE p.status = 'STAGING' LIMIT "
            + com.github.denrzv.repertorytranslator.application.planning.PlanStore.BATCH_SIZE + ")";
    private static final String STAGING_RUN_ITEMS = "DELETE FROM work_item WHERE rowid IN (SELECT w.rowid"
            + " FROM work_item w JOIN translation_run r ON r.run_id = w.run_id WHERE r.status = 'STAGING' LIMIT "
            + com.github.denrzv.repertorytranslator.application.execution.RunRepository.BATCH_SIZE + ")";

    /**
     * Removes the items of every {@code STAGING} plan in batches, then the plan rows (design D8). Each delete checks
     * the staging status in the same statement. Translation units and effective inputs are never deleted.
     *
     * @return how many staging plans were removed
     */
    static int removeStagingPlans(Connection connection) throws SQLException {
        while (execute(connection, STAGING_PLAN_ITEMS) > 0) {
            connection.commit();
        }
        int removed = execute(connection, "DELETE FROM translation_plan WHERE status = 'STAGING'");
        connection.commit();
        return removed;
    }

    /** Removes the work items of every {@code STAGING} run in batches, then the run rows. Returns how many runs. */
    static int removeStagingRuns(Connection connection) throws SQLException {
        while (execute(connection, STAGING_RUN_ITEMS) > 0) {
            connection.commit();
        }
        int removed = execute(connection, "DELETE FROM translation_run WHERE status = 'STAGING'");
        connection.commit();
        return removed;
    }

    /** Removes every staging revision and its rows; returns how many revisions were removed. */
    static int removeStagingRevisions(Connection connection) throws SQLException {
        return remove(connection, null);
    }

    /** Removes one staging revision and its rows; a published or missing revision is left unchanged. */
    static int removeStagingRevision(Connection connection, long revision) throws SQLException {
        return remove(connection, revision);
    }

    private static int remove(Connection connection, Long revision) throws SQLException {
        for (String sql : DELETES) {
            while (update(connection, sql, revision) > 0) {
                connection.commit();
            }
        }
        int removed = update(connection,
                "DELETE FROM memory_revision WHERE status = 'STAGING' AND (?1 IS NULL OR revision_id = ?1)", revision);
        connection.commit();
        return removed;
    }

    private static String batch(String table, String select) {
        return "DELETE FROM " + table + " WHERE rowid IN (" + select + " LIMIT "
                + com.github.denrzv.repertorytranslator.application.memory.MemoryWriter.BATCH_SIZE + ")";
    }

    private static int execute(Connection connection, String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            return statement.executeUpdate();
        }
    }

    private static int update(Connection connection, String sql, Long revision) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            if (revision == null) {
                statement.setNull(1, java.sql.Types.INTEGER);
            } else {
                statement.setLong(1, revision);
            }
            return statement.executeUpdate();
        }
    }
}
