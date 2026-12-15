package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.execution.RunExportService;
import com.github.denrzv.repertorytranslator.application.execution.RunQueries;
import com.github.denrzv.repertorytranslator.application.execution.RunStatusService;
import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.accounting.UnresolvedCharge;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateOrigin;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateQuality;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Read-only run status and successful-candidate queries on a {@code mode=ro} connection. */
final class SqliteRunQueries implements RunQueries {

    private static final String RUN = "SELECT r.run_id, r.plan_id, r.plan_digest, r.provider, r.state,"
            + " p.item_count, (SELECT COUNT(*) FROM translation_candidate c WHERE c.run_id = r.run_id),"
            + " r.context_json, r.context_digest"
            + " FROM translation_run r JOIN translation_plan p ON p.plan_id = r.plan_id"
            + " AND p.status = 'PUBLISHED' WHERE r.run_id = ? AND r.status = 'PUBLISHED'";
    private static final String WORK_ITEM_COUNTS = "SELECT kind, state, COUNT(*) FROM work_item WHERE run_id = ?"
            + " GROUP BY kind, state";
    private static final String SUCCEEDED_WORK_ITEMS = "SELECT position, kind FROM work_item"
            + " WHERE run_id = ? AND state = 'SUCCEEDED' ORDER BY position";
    private static final String WORK_ITEM_FAILURES = "SELECT position, kind, state, terminal_reason FROM work_item"
            + " WHERE run_id = ? AND state IN ('FAILED', 'STALE', 'UNRESOLVED') ORDER BY position";
    private static final String RESERVATION = "SELECT br.reservation_id, br.plan_id, br.plan_digest, br.provider,"
            + " br.operation, br.currency, br.budget_minor, p.outstanding_minor, p.settled_minor,"
            + " p.unresolved_minor FROM budget_reservation br JOIN budget_ledger_projection p"
            + " ON p.reservation_id = br.reservation_id WHERE br.reservation_id = ?";
    static final String OUTSTANDING_HOLDS_FROM = " FROM translation_attempt a"
            + " JOIN accounting_event e ON e.attempt_run_id = a.run_id AND e.attempt_position = a.position"
            + " AND e.attempt_sequence = a.sequence AND e.attempt_operation = a.operation AND e.kind = 'HOLD'"
            + " WHERE a.run_id = ? AND NOT EXISTS (SELECT 1 FROM accounting_event r"
            + " WHERE r.attempt_run_id = a.run_id AND r.attempt_position = a.position"
            + " AND r.attempt_sequence = a.sequence AND r.attempt_operation = a.operation AND r.kind = 'RESOLVE')";
    private static final String OUTSTANDING_HOLDS = "SELECT a.position, a.sequence, a.operation, a.request_id,"
            + " a.provider_request_id, a.trace_id, e.amount_minor, e.currency" + OUTSTANDING_HOLDS_FROM
            + " ORDER BY a.position, a.sequence, a.operation";
    private static final String CANDIDATES = "SELECT c.candidate_id, c.plan_id, c.plan_digest, c.origin,"
            + " c.attempt_sequence, c.request_id, c.provider, c.contract_version, c.settings_fingerprint,"
            + " c.model_type, c.effective_input_id, c.unit_id, c.row_key, c.target_text, c.quality,"
            + " c.evidence_json, c.created_at, c.position, s.snapshot_ref, s.rights_redistribution,"
            + " u.target_language, pi.position, pi.snapshot_id = c.snapshot_id, pi.unit_id,"
            + " pi.effective_input_id, sr.native_id FROM translation_candidate c"
            + " JOIN dataset_snapshot s ON s.snapshot_id = c.snapshot_id AND s.status = 'PUBLISHED'"
            + " JOIN translation_unit u ON u.unit_id = c.unit_id"
            + " LEFT JOIN source_rubric sr ON sr.snapshot_id = c.snapshot_id AND sr.row_key = c.row_key"
            + " LEFT JOIN plan_item pi ON pi.plan_id = ? AND pi.row_key = c.row_key"
            + " WHERE c.run_id = ? AND c.quality <> 'FAILED'"
            + " ORDER BY c.snapshot_id, c.row_key, u.target_language, c.candidate_id";

    private final Connection connection;

    SqliteRunQueries(Connection connection) {
        this.connection = connection;
    }

    @Override
    public Optional<RunStatusService.Status> status(long runId) {
        return inRead(() -> statusInTransaction(runId));
    }

    @Override
    public Optional<RunQueries.ExportData> exportData(long runId) {
        return inRead(() -> {
            RunRow run = run(runId);
            if (run == null) {
                return Optional.empty();
            }
            RunStatusService.Status status = status(run);
            ExecutionContext context = new ExecutionContext(run.planId(), run.planDigest(), run.contextJson(),
                    run.contextDigest());
            CandidateRows candidates = candidatesInTransaction(runId, run.planId());
            return Optional.of(new RunQueries.ExportData(status, candidates.candidates(), candidates.liveBindings(),
                    context, succeededWorkItems(runId)));
        });
    }

    private Optional<RunStatusService.Status> statusInTransaction(long runId) throws SQLException {
        RunRow run = run(runId);
        if (run == null) {
            return Optional.empty();
        }
        return Optional.of(status(run));
    }

    private RunStatusService.Status status(RunRow run) throws SQLException {
        long runId = run.runId();
        Counts counts = counts(runId);
        List<RunStatusService.Failure> failures = failures(runId);
        BudgetReservationView reservation = reservation("run-" + runId);
        List<UnresolvedCharge> charges = outstandingHolds(runId);
        return new RunStatusService.Status(run.runId(), run.planId(), run.planDigest(), run.provider(),
                run.state(), run.scheduledPlanItems(), run.candidates(), counts.total(), counts.byKind(),
                counts.byState(), failures, reservation, charges);
    }

    private RunRow run(long runId) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement(RUN)) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    return null;
                }
                return new RunRow(r.getLong(1), r.getLong(2), r.getString(3), ProviderName.parse(r.getString(4)),
                        RunState.valueOf(r.getString(5)), r.getLong(6), r.getLong(7), r.getString(8),
                        r.getString(9));
            }
        }
    }

    private Counts counts(long runId) throws SQLException {
        Map<WorkItemKind, Integer> byKind = new EnumMap<>(WorkItemKind.class);
        Map<WorkItemState, Integer> byState = new EnumMap<>(WorkItemState.class);
        for (WorkItemKind kind : WorkItemKind.values()) {
            byKind.put(kind, 0);
        }
        for (WorkItemState state : WorkItemState.values()) {
            byState.put(state, 0);
        }
        int total = 0;
        try (PreparedStatement s = connection.prepareStatement(WORK_ITEM_COUNTS)) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    int count = r.getInt(3);
                    byKind.merge(WorkItemKind.valueOf(r.getString(1)), count, Integer::sum);
                    byState.merge(WorkItemState.valueOf(r.getString(2)), count, Integer::sum);
                    total += count;
                }
            }
        }
        return new Counts(total, kindNames(byKind), stateNames(byState));
    }

    private static Map<String, Integer> kindNames(Map<WorkItemKind, Integer> counts) {
        Map<String, Integer> names = new LinkedHashMap<>();
        counts.forEach((kind, count) -> names.put(kind.name(), count));
        return names;
    }

    private static Map<String, Integer> stateNames(Map<WorkItemState, Integer> counts) {
        Map<String, Integer> names = new LinkedHashMap<>();
        counts.forEach((state, count) -> names.put(state.name(), count));
        return names;
    }

    private List<RunStatusService.Failure> failures(long runId) throws SQLException {
        List<RunStatusService.Failure> failures = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(WORK_ITEM_FAILURES)) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    failures.add(new RunStatusService.Failure(r.getInt(1), WorkItemKind.valueOf(r.getString(2)),
                            WorkItemState.valueOf(r.getString(3)), r.getString(4)));
                }
            }
        }
        return failures;
    }

    private BudgetReservationView reservation(String reservationId) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement(RESERVATION)) {
            s.setString(1, reservationId);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    return null;
                }
                String currency = r.getString(6);
                BudgetReservation.Scope scope = new BudgetReservation.Scope(r.getLong(2), r.getString(3),
                        ProviderName.parse(r.getString(4)), Operation.valueOf(r.getString(5)));
                BudgetReservationView view = new BudgetReservationView(reservationId, scope,
                        MoneyRules.fromMinor(r.getLong(7), currency), MoneyRules.fromMinor(r.getLong(8), currency),
                        MoneyRules.fromMinor(r.getLong(9), currency), MoneyRules.fromMinor(r.getLong(10), currency));
                view.available();
                return view;
            }
        }
    }

    private List<UnresolvedCharge> outstandingHolds(long runId) throws SQLException {
        List<UnresolvedCharge> charges = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(OUTSTANDING_HOLDS)) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    AttemptRef ref = new AttemptRef(runId, r.getInt(1), r.getInt(2),
                            Operation.valueOf(r.getString(3)));
                    charges.add(new UnresolvedCharge(ref, r.getString(4), r.getString(5), r.getString(6),
                            MoneyRules.fromMinor(r.getLong(7), r.getString(8))));
                }
            }
        }
        return charges;
    }

    private CandidateRows candidatesInTransaction(long runId, long planId) throws SQLException {
        List<RunExportService.Candidate> candidates = new ArrayList<>();
        List<RunQueries.LivePlanBinding> liveBindings = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(CANDIDATES)) {
            s.setLong(1, planId);
            s.setLong(2, runId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    candidates.add(candidate(runId, r));
                    liveBindings.add(livePlanBinding(r));
                }
            }
        }
        return new CandidateRows(List.copyOf(candidates), List.copyOf(liveBindings));
    }

    private static RunQueries.LivePlanBinding livePlanBinding(ResultSet r) throws SQLException {
        int position = r.getInt(22);
        Integer livePosition = r.wasNull() ? null : position;
        int snapshotMatch = r.getInt(23);
        Boolean snapshotMatches = r.wasNull() ? null : snapshotMatch != 0;
        return new RunQueries.LivePlanBinding(livePosition, snapshotMatches, r.getString(24), r.getString(25));
    }

    private List<RunQueries.SucceededWorkItem> succeededWorkItems(long runId) throws SQLException {
        List<RunQueries.SucceededWorkItem> items = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(SUCCEEDED_WORK_ITEMS)) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    items.add(new RunQueries.SucceededWorkItem(r.getInt(1),
                            WorkItemKind.valueOf(r.getString(2))));
                }
            }
        }
        return List.copyOf(items);
    }

    private static RunExportService.Candidate candidate(long runId, ResultSet r) throws SQLException {
        String provider = r.getString(7);
        int sequence = r.getInt(5);
        Integer attemptSequence = r.wasNull() ? null : sequence;
        NativeId nativeId = NativeId.ofNullable(Values.read(r, 26));
        return new RunExportService.Candidate(r.getLong(1), runId, r.getLong(2), r.getString(3),
                r.getString(19), RightsDecision.valueOf(r.getString(20)), r.getString(13), nativeId,
                r.getString(21), r.getString(14), CandidateOrigin.valueOf(r.getString(4)),
                CandidateQuality.valueOf(r.getString(15)),
                provider == null ? null : ProviderName.parse(provider), r.getString(10), r.getString(8),
                r.getString(9), r.getString(6), attemptSequence, r.getString(11), r.getString(12),
                JsonCodec.parseStrings(r.getString(16)), r.getInt(18), r.getString(17));
    }

    private <T> T inRead(Read<T> work) {
        try {
            return readInTransaction(work);
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read run", e);
        }
    }

    private <T> T readInTransaction(Read<T> work) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            T result = work.run();
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException | Error e) {
            rollbackQuietly();
            throw e;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private void rollbackQuietly() {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // The original failure is reported instead.
        }
    }

    @FunctionalInterface
    private interface Read<T> {
        T run() throws SQLException;
    }

    @Override
    public void close() {
        SqliteWorkspace.closeQuietly(connection);
    }

    private record RunRow(long runId, long planId, String planDigest, ProviderName provider, RunState state,
            long scheduledPlanItems, long candidates, String contextJson, String contextDigest) {
    }

    private record CandidateRows(List<RunExportService.Candidate> candidates,
            List<RunQueries.LivePlanBinding> liveBindings) {
    }

    private record Counts(int total, Map<String, Integer> byKind, Map<String, Integer> byState) {
    }
}
