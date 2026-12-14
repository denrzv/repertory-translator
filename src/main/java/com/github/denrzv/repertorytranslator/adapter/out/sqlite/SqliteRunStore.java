package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.execution.RunRepository;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.execution.Run;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * Run writes on the locked connection (execute-translation-runs, design D11). Staging requires an existing
 * published plan whose digest matches the run and an execution context bound to that plan and verified against its
 * stored digest. Work items may only be added to a staging run. A run is staged, its work items are written in
 * batches of at most {@value RunRepository#BATCH_SIZE}, each committed, and the run is published in one short
 * transaction. Candidates, attempts, usage and accounting rows are written by later groups.
 */
final class SqliteRunStore implements RunRepository {

    private static final String INSERT_RUN = "INSERT INTO translation_run (plan_id, plan_digest, provider,"
            + " settings_json, settings_fingerprint, contract_version, status, state, concurrency, max_attempts,"
            + " retry_policy_identity, memory_revision, glossary_version, profile_digest, context_json,"
            + " context_digest, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, 'STAGING', 'ACTIVE', ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String INSERT_WORK_ITEM = "INSERT INTO work_item (run_id, position, kind, target_id, state)"
            + " VALUES (?, ?, ?, ?, ?)";

    private final Connection connection;
    private final Clock clock;

    SqliteRunStore(Connection connection, Clock clock) {
        this.connection = connection;
        this.clock = clock;
        try {
            connection.setAutoCommit(false);
        } catch (SQLException e) {
            throw failure("cannot configure the workspace connection", e);
        }
    }

    @Override
    public int recoverAbandonedWork() {
        return new SqliteSnapshotStore(connection, clock).removeAbandonedStaging();
    }

    @Override
    public long stage(Run run, ExecutionContext context) {
        if (run.planId() != context.planId() || !run.planDigest().equals(context.planDigest())) {
            throw new IllegalArgumentException("the execution context is not bound to the run's plan");
        }
        return write("cannot stage the run", () -> {
            if (!publishedPlanMatches(run.planId(), run.planDigest())) {
                throw new IllegalStateException("plan " + run.planId()
                        + " is not a published plan with the run's digest");
            }
            try (PreparedStatement s = connection.prepareStatement(INSERT_RUN + " RETURNING run_id")) {
                int i = 1;
                s.setLong(i++, run.planId());
                s.setString(i++, run.planDigest());
                s.setString(i++, run.provider().id());
                s.setString(i++, run.settingsJson());
                s.setString(i++, run.settingsFingerprint());
                s.setString(i++, run.contractVersion());
                s.setInt(i++, run.concurrency());
                s.setInt(i++, run.maxAttempts());
                s.setString(i++, run.retryPolicyIdentity());
                s.setLong(i++, run.memoryRevision());
                s.setLong(i++, run.glossaryVersion());
                text(s, i++, run.profileDigest());
                s.setString(i++, context.contextJson());
                s.setString(i++, context.contextDigest());
                s.setString(i, clock.instant().toString());
                try (ResultSet keys = s.executeQuery()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    @Override
    public void writeWorkItems(long runId, List<WorkItem> items) {
        if (items.size() > BATCH_SIZE) {
            throw new IllegalArgumentException("a work item batch holds at most " + BATCH_SIZE + " items");
        }
        write("cannot write work items", () -> {
            if (!isStaging(runId)) {
                throw new IllegalStateException("work items may only be written to a staging run");
            }
            try (PreparedStatement s = connection.prepareStatement(INSERT_WORK_ITEM)) {
                for (WorkItem item : items) {
                    s.setLong(1, runId);
                    s.setInt(2, item.position());
                    s.setString(3, item.kind().name());
                    s.setString(4, item.targetId());
                    s.setString(5, item.state().name());
                    s.addBatch();
                }
                s.executeBatch();
            }
            return null;
        });
    }

    @Override
    public void publish(long runId) {
        write("cannot publish the run", () -> {
            try (PreparedStatement s = connection.prepareStatement(
                    "UPDATE translation_run SET status = 'PUBLISHED' WHERE run_id = ? AND status = 'STAGING'")) {
                s.setLong(1, runId);
                if (s.executeUpdate() != 1) {
                    throw new SQLException("run " + runId + " is not staging");
                }
            }
            return null;
        });
    }

    @Override
    public Optional<StoredRun> load(long runId) {
        return read("cannot load the run", () -> {
            try (PreparedStatement s = connection.prepareStatement(
                    "SELECT status, plan_id, plan_digest, provider, settings_json, settings_fingerprint,"
                            + " contract_version, state, concurrency, max_attempts, retry_policy_identity,"
                            + " memory_revision, glossary_version, profile_digest, context_json, context_digest"
                            + " FROM translation_run WHERE run_id = ?")) {
                s.setLong(1, runId);
                try (ResultSet r = s.executeQuery()) {
                    if (!r.next() || !"PUBLISHED".equals(r.getString(1))) {
                        return Optional.<StoredRun>empty();
                    }
                    if (!publishedPlanMatches(r.getLong(2), r.getString(3))) {
                        throw new IllegalStateException("run " + runId
                                + " is not bound to its published plan");
                    }
                    ExecutionContext context = new ExecutionContext(r.getLong(2), r.getString(3),
                            r.getString(15), r.getString(16));
                    Run run = new Run(r.getLong(2), r.getString(3), ProviderName.parse(r.getString(4)),
                            r.getString(5), r.getString(6), r.getString(7), r.getInt(9), r.getInt(10),
                            r.getString(11), r.getLong(12), r.getInt(13), r.getString(14),
                            RunState.valueOf(r.getString(8)));
                    return Optional.of(new StoredRun(runId, run, context));
                }
            }
        });
    }

    @Override
    public void close() {
        SqliteWorkspace.closeQuietly(connection);
    }

    private boolean publishedPlanMatches(long planId, String planDigest) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT 1 FROM translation_plan WHERE plan_id = ? AND plan_digest = ? AND status = 'PUBLISHED'")) {
            s.setLong(1, planId);
            s.setString(2, planDigest);
            try (ResultSet r = s.executeQuery()) {
                return r.next();
            }
        }
    }

    private boolean isStaging(long runId) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement("SELECT status FROM translation_run WHERE run_id = ?")) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                return r.next() && "STAGING".equals(r.getString(1));
            }
        }
    }

    private static void text(PreparedStatement s, int index, String value) throws SQLException {
        if (value == null) {
            s.setNull(index, Types.VARCHAR);
        } else {
            s.setString(index, value);
        }
    }

    /** One write transaction. */
    private <T> T write(String failureMessage, Read<T> step) {
        try {
            T result = step.run();
            connection.commit();
            return result;
        } catch (SQLException e) {
            rollbackQuietly();
            throw failure(failureMessage, e);
        } catch (RuntimeException e) {
            rollbackQuietly();
            throw e;
        }
    }

    /** One read transaction, committing the read snapshot at the end. */
    private <T> T read(String failureMessage, Read<T> step) {
        try {
            T result = step.run();
            connection.commit();
            return result;
        } catch (SQLException e) {
            rollbackQuietly();
            throw failure(failureMessage, e);
        } catch (RuntimeException e) {
            rollbackQuietly();
            throw e;
        }
    }

    private void rollbackQuietly() {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // The original failure is reported instead.
        }
    }

    private static IllegalStateException failure(String message, Throwable cause) {
        return new IllegalStateException(message, cause);
    }

    @FunctionalInterface
    private interface Read<T> {
        T run() throws SQLException;
    }
}
