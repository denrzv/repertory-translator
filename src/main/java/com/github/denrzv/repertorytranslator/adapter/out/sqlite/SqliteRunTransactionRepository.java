package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.execution.RunTransactionRepository;
import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.execution.Attempt;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptState;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Transaction-bound run publication, attempt and work-item writes (execute-translation-runs, design D5/D11). This
 * class never commits or rolls back; the outer {@link SqliteExecutionTransaction} owns the short transaction.
 */
final class SqliteRunTransactionRepository implements RunTransactionRepository {

    private static final String INSERT_ATTEMPT = "INSERT INTO translation_attempt (run_id, position, sequence,"
            + " state, operation, request_id, contract_version, settings_fingerprint, payload_digest,"
            + " reservation_id, reserved_amount_minor, failure_kind, reason, billing_certainty, retry_count,"
            + " next_retry_time, provider_request_id, trace_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
            + " ?, ?, ?)";
    private static final String SELECT_ATTEMPT = "SELECT state, request_id, reservation_id, contract_version,"
            + " settings_fingerprint, payload_digest, failure_kind, reason, billing_certainty, retry_count,"
            + " next_retry_time, provider_request_id, trace_id FROM translation_attempt WHERE run_id = ?"
            + " AND position = ? AND sequence = ? AND operation = ?";

    private final Connection connection;

    SqliteRunTransactionRepository(Connection connection) {
        this.connection = connection;
    }

    @Override
    public void publish(long runId, List<WorkItem> expectedItems) {
        List<WorkItem> staged = stagedWorkItems(runId);
        if (!staged.equals(List.copyOf(expectedItems))) {
            throw new IllegalStateException("staged work-item membership of run " + runId
                    + " does not match the derived work items");
        }
        try (PreparedStatement s = connection.prepareStatement(
                "UPDATE translation_run SET status = 'PUBLISHED' WHERE run_id = ? AND status = 'STAGING'")) {
            s.setLong(1, runId);
            if (s.executeUpdate() != 1) {
                throw new IllegalStateException("run " + runId + " is not a staging run");
            }
        } catch (SQLException e) {
            throw failure("cannot publish run " + runId, e);
        }
    }

    private List<WorkItem> stagedWorkItems(long runId) {
        String status = runStatus(runId);
        if (!"STAGING".equals(status)) {
            throw new IllegalStateException("run " + runId + " is not a staging run");
        }
        return workItems(runId);
    }

    private String runStatus(long runId) {
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT status FROM translation_run WHERE run_id = ?")) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    throw new IllegalStateException("unknown run " + runId);
                }
                return r.getString(1);
            }
        } catch (SQLException e) {
            throw failure("cannot read run " + runId, e);
        }
    }

    @Override
    public int nextAttemptSequence(long runId, int position, Operation operation) {
        try (PreparedStatement s = connection.prepareStatement("SELECT COALESCE(MAX(sequence), 0) + 1"
                + " FROM translation_attempt WHERE run_id = ? AND position = ? AND operation = ?")) {
            s.setLong(1, runId);
            s.setInt(2, position);
            s.setString(3, operation.name());
            try (ResultSet r = s.executeQuery()) {
                r.next();
                return r.getInt(1);
            }
        } catch (SQLException e) {
            throw failure("cannot read the next attempt sequence", e);
        }
    }

    @Override
    public void insertAttempt(AttemptRef ref, Attempt attempt) {
        Objects.requireNonNull(ref, "ref");
        Objects.requireNonNull(attempt, "attempt");
        requireAttemptBinding(ref, attempt);
        try (PreparedStatement s = connection.prepareStatement(INSERT_ATTEMPT)) {
            int i = 1;
            s.setLong(i++, ref.runId());
            s.setInt(i++, ref.workItemPosition());
            s.setInt(i++, ref.sequence());
            s.setString(i++, attempt.state().name());
            s.setString(i++, attempt.operation().name());
            s.setString(i++, attempt.requestId());
            s.setString(i++, attempt.contractVersion());
            s.setString(i++, attempt.settingsFingerprint());
            s.setString(i++, attempt.payloadDigest());
            nullableText(s, i++, attempt.reservationId());
            if (attempt.reservedAmount() == null) {
                s.setNull(i++, Types.INTEGER);
            } else {
                s.setLong(i++, MoneyRules.toMinor(attempt.reservedAmount()));
            }
            nullableText(s, i++, attempt.failureKind() == null ? null : attempt.failureKind().name());
            nullableText(s, i++, attempt.reason());
            s.setString(i++, attempt.billingCertainty().name());
            s.setInt(i++, attempt.retryCount());
            nullableText(s, i++, attempt.nextRetryTime() == null ? null : attempt.nextRetryTime().toString());
            nullableText(s, i++, attempt.providerRequestId());
            nullableText(s, i, attempt.traceId());
            s.executeUpdate();
        } catch (SQLException e) {
            throw failure("cannot insert attempt " + ref, e);
        }
    }

    private static void requireAttemptBinding(AttemptRef ref, Attempt attempt) {
        if (attempt.state() != AttemptState.IN_FLIGHT) {
            throw new IllegalArgumentException("a new attempt must be IN_FLIGHT");
        }
        if (attempt.sequence() != ref.sequence() || attempt.operation() != ref.operation()) {
            throw new IllegalArgumentException("attempt identity does not match its reference");
        }
        requireText(attempt.requestId(), "requestId");
        requireText(attempt.contractVersion(), "contractVersion");
        requireText(attempt.settingsFingerprint(), "settingsFingerprint");
        requireText(attempt.payloadDigest(), "payloadDigest");
        if ((attempt.reservationId() == null) != (attempt.reservedAmount() == null)) {
            throw new IllegalArgumentException("an attempt reservation ID and amount are set together or both null");
        }
        if (attempt.reservedAmount() != null) {
            MoneyRules.exact(attempt.reservedAmount());
        }
    }

    @Override
    public Optional<StoredAttempt> attempt(AttemptRef ref) {
        try (PreparedStatement s = connection.prepareStatement(SELECT_ATTEMPT)) {
            bindRef(s, ref);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    return Optional.empty();
                }
                return Optional.of(readAttempt(ref, r));
            }
        } catch (SQLException e) {
            throw failure("cannot read attempt " + ref, e);
        }
    }

    private static StoredAttempt readAttempt(AttemptRef ref, ResultSet r) throws SQLException {
        String failure = r.getString(7);
        return new StoredAttempt(ref, AttemptState.valueOf(r.getString(1)), r.getString(2), r.getString(3),
                r.getString(4), r.getString(5), r.getString(6), failure == null ? null : FailureKind.valueOf(failure),
                r.getString(8), BillingCertainty.valueOf(r.getString(9)), r.getInt(10), instant(r.getString(11)),
                r.getString(12), r.getString(13));
    }

    @Override
    public void recordAttemptOutcome(AttemptRef ref, AttemptOutcome outcome) {
        Objects.requireNonNull(ref, "ref");
        Objects.requireNonNull(outcome, "outcome");
        StoredAttempt current = attempt(ref).orElseThrow(
                () -> new IllegalArgumentException("unknown attempt " + ref));
        if (current.state() == AttemptState.IN_FLIGHT) {
            updateAttemptOutcome(ref, outcome);
            return;
        }
        if (!sameOutcome(current, outcome)) {
            throw new IllegalStateException("conflicting repeated outcome persistence for attempt " + ref);
        }
    }

    @Override
    public void reconcileAttempt(AttemptRef ref) {
        Objects.requireNonNull(ref, "ref");
        StoredAttempt current = attempt(ref).orElseThrow(
                () -> new IllegalArgumentException("unknown attempt " + ref));
        if (current.state() == AttemptState.SUCCEEDED || current.state() == AttemptState.FAILED) {
            return;
        }
        if (current.state() != AttemptState.UNRESOLVED) {
            throw new IllegalStateException("attempt " + ref + " is not unresolved");
        }
        try (PreparedStatement s = connection.prepareStatement("UPDATE translation_attempt SET state = 'FAILED'"
                + " WHERE run_id = ? AND position = ? AND sequence = ? AND operation = ? AND state = 'UNRESOLVED'")) {
            s.setLong(1, ref.runId());
            s.setInt(2, ref.workItemPosition());
            s.setInt(3, ref.sequence());
            s.setString(4, ref.operation().name());
            if (s.executeUpdate() != 1) {
                throw new IllegalStateException("conflicting reconciliation of attempt " + ref);
            }
        } catch (SQLException e) {
            throw failure("cannot reconcile attempt " + ref, e);
        }
    }

    private static boolean sameOutcome(StoredAttempt current, AttemptOutcome outcome) {
        return current.state() == outcome.state() && current.failureKind() == outcome.failureKind()
                && Objects.equals(current.reason(), outcome.reason())
                && current.billingCertainty() == outcome.billingCertainty()
                && Objects.equals(current.nextRetryTime(), outcome.nextRetryTime())
                && Objects.equals(current.providerRequestId(), outcome.providerRequestId())
                && Objects.equals(current.traceId(), outcome.traceId());
    }

    private void updateAttemptOutcome(AttemptRef ref, AttemptOutcome outcome) {
        try (PreparedStatement s = connection.prepareStatement("UPDATE translation_attempt SET state = ?,"
                + " failure_kind = ?, reason = ?, billing_certainty = ?, next_retry_time = ?, provider_request_id = ?,"
                + " trace_id = ? WHERE run_id = ? AND position = ? AND sequence = ? AND operation = ?"
                + " AND state = 'IN_FLIGHT'")) {
            int i = 1;
            s.setString(i++, outcome.state().name());
            nullableText(s, i++, outcome.failureKind() == null ? null : outcome.failureKind().name());
            nullableText(s, i++, outcome.reason());
            s.setString(i++, outcome.billingCertainty().name());
            nullableText(s, i++, outcome.nextRetryTime() == null ? null : outcome.nextRetryTime().toString());
            nullableText(s, i++, outcome.providerRequestId());
            nullableText(s, i++, outcome.traceId());
            s.setLong(i++, ref.runId());
            s.setInt(i++, ref.workItemPosition());
            s.setInt(i++, ref.sequence());
            s.setString(i, ref.operation().name());
            if (s.executeUpdate() != 1) {
                throw new IllegalStateException("conflicting repeated outcome persistence for attempt " + ref);
            }
        } catch (SQLException e) {
            throw failure("cannot record the outcome of attempt " + ref, e);
        }
    }

    @Override
    public void transitionWorkItem(long runId, int position, WorkItemState expectedFrom, WorkItemState to,
            String terminalReason) {
        CurrentWorkItem current = currentWorkItem(runId, position);
        if (current.state() == expectedFrom) {
            updateWorkItem(runId, position, expectedFrom, to, terminalReason);
            return;
        }
        if (to != WorkItemState.IN_FLIGHT && current.state() == to
                && Objects.equals(current.terminalReason(), terminalReason)) {
            return;
        }
        throw new IllegalStateException("conflicting work-item transition for run " + runId + " position "
                + position + ": was " + current.state() + " and cannot become " + to);
    }

    private record CurrentWorkItem(WorkItemState state, String terminalReason) {
    }

    private CurrentWorkItem currentWorkItem(long runId, int position) {
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT state, terminal_reason FROM work_item WHERE run_id = ? AND position = ?")) {
            s.setLong(1, runId);
            s.setInt(2, position);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    throw new IllegalArgumentException("unknown work item " + runId + "/" + position);
                }
                return new CurrentWorkItem(WorkItemState.valueOf(r.getString(1)), r.getString(2));
            }
        } catch (SQLException e) {
            throw failure("cannot read work item " + runId + "/" + position, e);
        }
    }

    private void updateWorkItem(long runId, int position, WorkItemState expectedFrom, WorkItemState to,
            String terminalReason) {
        try (PreparedStatement s = connection.prepareStatement("UPDATE work_item SET state = ?,"
                + " terminal_reason = ? WHERE run_id = ? AND position = ? AND state = ?")) {
            s.setString(1, to.name());
            nullableText(s, 2, terminalReason);
            s.setLong(3, runId);
            s.setInt(4, position);
            s.setString(5, expectedFrom.name());
            if (s.executeUpdate() != 1) {
                throw new IllegalStateException("conflicting work-item transition for run " + runId + " position "
                        + position);
            }
        } catch (SQLException e) {
            throw failure("cannot transition work item " + runId + "/" + position, e);
        }
    }

    @Override
    public List<WorkItem> workItems(long runId) {
        return readWorkItems("SELECT position, kind, target_id, state FROM work_item WHERE run_id = ?"
                + " ORDER BY position", runId);
    }

    @Override
    public Optional<WorkItem> workItem(long runId, int position) {
        try (PreparedStatement s = connection.prepareStatement("SELECT position, kind, target_id, state"
                + " FROM work_item WHERE run_id = ? AND position = ?")) {
            s.setLong(1, runId);
            s.setInt(2, position);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? Optional.of(readWorkItem(r)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw failure("cannot read work item " + runId + "/" + position, e);
        }
    }

    @Override
    public List<WorkItem> pendingDispatchWorkItems(long runId) {
        return readWorkItems("SELECT position, kind, target_id, state FROM work_item WHERE run_id = ?"
                + " AND state = 'PENDING' AND kind = 'DISPATCH' ORDER BY position", runId);
    }

    @Override
    public List<WorkItem> pendingWorkItems(long runId) {
        return readWorkItems("SELECT position, kind, target_id, state FROM work_item WHERE run_id = ?"
                + " AND state = 'PENDING' ORDER BY position", runId);
    }

    @Override
    public List<AttemptRef> inFlightAttempts(long runId) {
        try (PreparedStatement s = connection.prepareStatement("SELECT run_id, position, sequence, operation"
                + " FROM translation_attempt WHERE run_id = ? AND state = 'IN_FLIGHT' ORDER BY position, sequence")) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                List<AttemptRef> refs = new ArrayList<>();
                while (r.next()) {
                    refs.add(new AttemptRef(r.getLong(1), r.getInt(2), r.getInt(3),
                            Operation.valueOf(r.getString(4))));
                }
                return List.copyOf(refs);
            }
        } catch (SQLException e) {
            throw failure("cannot read in-flight attempts of run " + runId, e);
        }
    }

    private List<WorkItem> readWorkItems(String sql, long runId) {
        try (PreparedStatement s = connection.prepareStatement(sql)) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                List<WorkItem> items = new ArrayList<>();
                while (r.next()) {
                    items.add(readWorkItem(r));
                }
                return List.copyOf(items);
            }
        } catch (SQLException e) {
            throw failure("cannot read work items of run " + runId, e);
        }
    }

    private static WorkItem readWorkItem(ResultSet r) throws SQLException {
        return new WorkItem(r.getInt(1), WorkItemKind.valueOf(r.getString(2)), r.getString(3),
                WorkItemState.valueOf(r.getString(4)));
    }

    @Override
    public boolean hasUnresolvedWorkItem(long runId) {
        return existsWorkItem("SELECT EXISTS (SELECT 1 FROM work_item WHERE run_id = ? AND state = 'UNRESOLVED')",
                runId);
    }

    @Override
    public boolean hasOutstandingHold(long runId) {
        return existsWorkItem("SELECT EXISTS (SELECT 1" + SqliteRunQueries.OUTSTANDING_HOLDS_FROM + ")", runId);
    }

    @Override
    public boolean hasNonTerminalWorkItem(long runId) {
        return existsWorkItem("SELECT EXISTS (SELECT 1 FROM work_item WHERE run_id = ?"
                + " AND state IN ('PENDING', 'IN_FLIGHT', 'RETRY_WAIT', 'UNRESOLVED'))", runId);
    }

    @Override
    public RunState runState(long runId) {
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT state FROM translation_run WHERE run_id = ? AND status = 'PUBLISHED'")) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    throw new IllegalArgumentException("unknown published run " + runId);
                }
                return RunState.valueOf(r.getString(1));
            }
        } catch (SQLException e) {
            throw failure("cannot read the state of run " + runId, e);
        }
    }

    private boolean existsWorkItem(String sql, long runId) {
        try (PreparedStatement s = connection.prepareStatement(sql)) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                return r.next() && r.getInt(1) != 0;
            }
        } catch (SQLException e) {
            throw failure("cannot inspect work-item states of run " + runId, e);
        }
    }

    @Override
    public void updateRunState(long runId, RunState state) {
        try (PreparedStatement s = connection.prepareStatement(
                "UPDATE translation_run SET state = ? WHERE run_id = ? AND status = 'PUBLISHED'")) {
            s.setString(1, state.name());
            s.setLong(2, runId);
            if (s.executeUpdate() != 1) {
                throw new IllegalStateException("run " + runId + " is not a published run");
            }
        } catch (SQLException e) {
            throw failure("cannot update the state of run " + runId, e);
        }
    }

    @Override
    public long snapshotId(String snapshotRef) {
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT snapshot_id FROM dataset_snapshot WHERE snapshot_ref = ? AND status = 'PUBLISHED'")) {
            s.setString(1, snapshotRef);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    throw new IllegalStateException("snapshot " + snapshotRef + " is not published");
                }
                return r.getLong(1);
            }
        } catch (SQLException e) {
            throw failure("cannot read snapshot " + snapshotRef, e);
        }
    }

    private static void bindRef(PreparedStatement s, AttemptRef ref) throws SQLException {
        s.setLong(1, ref.runId());
        s.setInt(2, ref.workItemPosition());
        s.setInt(3, ref.sequence());
        s.setString(4, ref.operation().name());
    }

    private static Instant instant(String text) {
        return text == null ? null : Instant.parse(text);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    private static void nullableText(PreparedStatement s, int index, String value) throws SQLException {
        if (value == null) {
            s.setNull(index, Types.VARCHAR);
        } else {
            s.setString(index, value);
        }
    }

    private static IllegalStateException failure(String message, Throwable cause) {
        return new IllegalStateException(message, cause);
    }
}
