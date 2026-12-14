package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.execution.RunRepository;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.execution.Run;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** V005, staged run writes, staging invisibility, foreign keys and recovery (design D11). */
class SqliteRunStoreTest {

    private static final Path TREE = Path.of("src/test/resources/planning/plan-tree.jsonl");
    private static final String PLAN = "plan";
    private static final String FINGERPRINT = "a".repeat(64);
    private static final String CONTEXT_JSON = "{\"requests\":[]}";
    private static final String CONTEXT_DIGEST = sha256(CONTEXT_JSON);

    @TempDir
    Path workspace;

    private final PlanService service = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
            new JsonProfileReader(), new JsonReportCodec());

    private record Plan(long planId, String digest) {
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Plan createPlan() {
        TestImports.importFile("jsonl", PLAN, TREE, workspace);
        PlanService.Created created = service.create(request(workspace, PLAN));
        return new Plan(created.planId(), created.plan().digest());
    }

    private static Run run(long planId, String planDigest) {
        return new Run(planId, planDigest, ProviderName.MOCK, "{}", FINGERPRINT, "mock-v1", 4, 3, "retry-v1", 0, 0,
                FINGERPRINT, RunState.ACTIVE);
    }

    private static ExecutionContext context(long planId, String planDigest) {
        return new ExecutionContext(planId, planDigest, CONTEXT_JSON, CONTEXT_DIGEST);
    }

    private static PlanRequest request(Path workspace, String dataset) {
        return new PlanRequest(dataset, null, new PlanRequest.Filters(false, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of()), null, false, null, null, null, null, null,
                null, workspace);
    }

    private static WorkItem workItem() {
        return new WorkItem(1, WorkItemKind.DISPATCH, "rq-1", WorkItemState.PENDING);
    }

    @Test
    void v005AppliesToAFreshWorkspace() throws SQLException {
        TestMemory.STORAGE.openRunForWrite(workspace).close();

        assertThat(TestImports.rows(workspace, "SELECT version || ':' || name || ':' || length(sha256)"
                + " FROM schema_migration WHERE version = 5")).containsExactly("5:execution:64");
        assertThat(TestImports.rows(workspace, "PRAGMA foreign_key_check")).isEmpty();
    }

    @Test
    void stagingRunIsInvisibleAndRecoveredByAnotherMutatingCommand() throws SQLException {
        Plan plan = createPlan();

        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            long runId = runs.stage(run(plan.planId(), plan.digest()), context(plan.planId(), plan.digest()));
            runs.writeWorkItems(runId, List.of(workItem()));
            // No publish: this simulates a `run start` killed before publication.
        }

        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM translation_run WHERE status = 'STAGING'"))
                .containsExactly("1");
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM work_item")).containsExactly("1");

        TestMemory.build(PLAN, workspace);

        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM translation_run")).containsExactly("0");
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM work_item")).containsExactly("0");
    }

    @Test
    void stagingARunRejectsAnUnknownPlan() {
        Plan plan = createPlan();
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            assertThatThrownBy(() -> runs.stage(run(999L, plan.digest()), context(999L, plan.digest())))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void stagingRejectsAMismatchedPlanDigest() throws SQLException {
        Plan plan = createPlan();
        String wrong = "b".repeat(64);
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            assertThatThrownBy(() -> runs.stage(run(plan.planId(), wrong), context(plan.planId(), wrong)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("published");
        }
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM translation_run")).containsExactly("0");
    }

    @Test
    void stagingRejectsAStagingPlan() throws SQLException {
        Plan plan = createPlan();
        TestImports.execute(workspace, "UPDATE translation_plan SET status = 'STAGING' WHERE plan_id = "
                + plan.planId());
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            assertThatThrownBy(() -> runs.stage(run(plan.planId(), plan.digest()),
                    context(plan.planId(), plan.digest()))).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("published");
        }
    }

    @Test
    void writingWorkItemsToAPublishedRunIsRejected() {
        Plan plan = createPlan();
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            long runId = runs.stage(run(plan.planId(), plan.digest()), context(plan.planId(), plan.digest()));
            runs.publish(runId);
            assertThatThrownBy(() -> runs.writeWorkItems(runId, List.of(workItem())))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("staging");
        }
    }

    @Test
    void recoveryPreservesPublishedRuns() throws SQLException {
        Plan plan = createPlan();
        long published;
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            published = runs.stage(run(plan.planId(), plan.digest()), context(plan.planId(), plan.digest()));
            runs.writeWorkItems(published, List.of(workItem()));
            runs.publish(published);
            long abandoned = runs.stage(run(plan.planId(), plan.digest()), context(plan.planId(), plan.digest()));
            runs.writeWorkItems(abandoned, List.of(workItem()));
            // The second run is left STAGING (killed run start).
        }

        TestMemory.build(PLAN, workspace);

        assertThat(TestImports.rows(workspace, "SELECT run_id || ':' || status FROM translation_run"))
                .containsExactly(published + ":PUBLISHED");
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM work_item")).containsExactly("1");
    }

    @Test
    void publishedWorkItemMembershipIsImmutableAtTheDatabase() throws SQLException {
        Plan plan = createPlan();
        long runId;
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            runId = runs.stage(run(plan.planId(), plan.digest()), context(plan.planId(), plan.digest()));
            runs.writeWorkItems(runId, List.of(workItem()));
            runs.publish(runId);
        }
        assertThatThrownBy(() -> TestImports.execute(workspace, "INSERT INTO work_item (run_id, position, kind,"
                + " target_id, state) VALUES (" + runId + ", 2, 'DISPATCH', 'rq-2', 'PENDING')"))
                .isInstanceOf(SQLException.class).hasMessageContaining("staging");
        assertThatThrownBy(() -> TestImports.execute(workspace, "DELETE FROM work_item WHERE run_id = " + runId))
                .isInstanceOf(SQLException.class).hasMessageContaining("immutable");
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM work_item")).containsExactly("1");
    }

    @Test
    void usageAndAccountingRowsRequireAnExistingAttempt() throws SQLException {
        Plan plan = createPlan();
        long runId;
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            runId = runs.stage(run(plan.planId(), plan.digest()), context(plan.planId(), plan.digest()));
            runs.writeWorkItems(runId, List.of(workItem()));
            runs.publish(runId);
        }
        executeWithForeignKeys("INSERT INTO budget_reservation (reservation_id, plan_id, plan_digest, provider,"
                + " operation, currency, budget_minor, created_at) VALUES ('res-1', " + plan.planId() + ", '"
                + plan.digest() + "', 'mock', 'TRANSLATE', 'USD', 100000, 'now')");

        String attempt = "INSERT INTO translation_attempt (run_id, position, sequence, state, operation, request_id,"
                + " contract_version, settings_fingerprint, payload_digest, reservation_id, reserved_amount_minor,"
                + " billing_certainty, retry_count) VALUES (" + runId + ", 1, 1, 'IN_FLIGHT', 'TRANSLATE'," + " 'rq-1', 'mock-v1', '" + FINGERPRINT + "', '" + "p".repeat(64) + "', 'res-1', 1000, 'UNKNOWN', 0)";
        assertForeignKeyViolation("INSERT INTO usage_event (run_id, sequence, request_id, position,"
                + " attempt_sequence, operation, provider, contract_version, settings_fingerprint,"
                + " reserved_amount_minor, currency, reported_usage, billing_certainty, recorded_at) VALUES ("
                + runId + ", 1, 'rq-1', 1, 9, 'TRANSLATE', 'mock', 'mock-v1', '" + FINGERPRINT
                + "', 0, 'USD', 'UNKNOWN', 'UNKNOWN', 'now')");
        assertForeignKeyViolation("INSERT INTO accounting_event (reservation_id, sequence, kind, amount_minor,"
                + " currency, attempt_run_id, attempt_position, attempt_sequence, attempt_operation, recorded_at)"
                + " VALUES ('res-1', 1, 'RESERVE', 1000, 'USD', " + runId + ", 1, 9, 'TRANSLATE', 'now')");

        executeWithForeignKeys(attempt);
        executeWithForeignKeys("INSERT INTO usage_event (run_id, sequence, request_id, position, attempt_sequence,"
                + " operation, provider, contract_version, settings_fingerprint, reserved_amount_minor, currency,"
                + " reported_usage, billing_certainty, recorded_at) VALUES (" + runId + ", 1, 'rq-1', 1, 1,"
                + " 'TRANSLATE', 'mock', 'mock-v1', '" + FINGERPRINT + "', 0, 'USD', 'UNKNOWN', 'UNKNOWN', 'now')");
        executeWithForeignKeys("INSERT INTO accounting_event (reservation_id, sequence, kind, amount_minor,"
                + " currency, attempt_run_id, attempt_position, attempt_sequence, attempt_operation, recorded_at)"
                + " VALUES ('res-1', 1, 'RESERVE', 1000, 'USD', " + runId + ", 1, 1, 'TRANSLATE', 'now')");
        assertThatThrownBy(() -> executeWithForeignKeys(attempt)).isInstanceOf(SQLException.class)
                .hasMessageContaining("UNIQUE constraint failed");
    }

    @Test
    void publishedWorkItemIdentityIsImmutableWhileExecutionStateMayChange() throws SQLException {
        Plan plan = createPlan();
        long runId;
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            runId = runs.stage(run(plan.planId(), plan.digest()), context(plan.planId(), plan.digest()));
            runs.writeWorkItems(runId, List.of(workItem()));
            runs.publish(runId);
        }
        TestImports.execute(workspace, "UPDATE work_item SET state = 'IN_FLIGHT' WHERE run_id = " + runId);
        assertThat(TestImports.rows(workspace, "SELECT state FROM work_item WHERE run_id = " + runId))
                .containsExactly("IN_FLIGHT");

        assertThatThrownBy(() -> TestImports.execute(workspace,
                "UPDATE work_item SET kind = 'APPLY' WHERE run_id = " + runId))
                .isInstanceOf(SQLException.class).hasMessageContaining("immutable");
        assertThatThrownBy(() -> TestImports.execute(workspace,
                "UPDATE work_item SET target_id = 'rq-other' WHERE run_id = " + runId))
                .isInstanceOf(SQLException.class).hasMessageContaining("immutable");
        assertThatThrownBy(() -> TestImports.execute(workspace,
                "UPDATE work_item SET position = 2 WHERE run_id = " + runId))
                .isInstanceOf(SQLException.class).hasMessageContaining("immutable");
        assertThat(TestImports.rows(workspace, "SELECT position || '|' || kind || '|' || target_id || '|' || state"
                + " FROM work_item WHERE run_id = " + runId)).containsExactly("1|DISPATCH|rq-1|IN_FLIGHT");
    }

    @Test
    void accountingEventDatabaseTriggersEnforceCurrencyAndAttemptBinding() throws SQLException {
        Plan plan = createPlan();
        long runId;
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            runId = runs.stage(run(plan.planId(), plan.digest()), context(plan.planId(), plan.digest()));
            runs.writeWorkItems(runId, List.of(workItem()));
            runs.publish(runId);
        }
        executeWithForeignKeys("INSERT INTO budget_reservation (reservation_id, plan_id, plan_digest, provider,"
                + " operation, currency, budget_minor, created_at) VALUES ('res-1', " + plan.planId() + ", '"
                + plan.digest() + "', 'mock', 'TRANSLATE', 'USD', 100000, 'now')");
        executeWithForeignKeys("INSERT INTO translation_attempt (run_id, position, sequence, state, operation,"
                + " request_id, contract_version, settings_fingerprint, payload_digest, reservation_id,"
                + " reserved_amount_minor, billing_certainty, retry_count) VALUES (" + runId + ", 1, 1,"
                + " 'IN_FLIGHT', 'TRANSLATE', 'rq-1', 'mock-v1', '" + FINGERPRINT + "', '" + "p".repeat(64)
                + "', 'res-1', 1000, 'UNKNOWN', 0)");
        assertThatThrownBy(() -> executeWithForeignKeys("INSERT INTO accounting_event (reservation_id, sequence,"
                + " kind, amount_minor, currency, attempt_run_id, attempt_position, attempt_sequence,"
                + " attempt_operation, recorded_at) VALUES ('res-1', 1, 'RESERVE', 1000, 'EUR', " + runId
                + ", 1, 1, 'TRANSLATE', 'now')"))
                .isInstanceOf(SQLException.class).hasMessageContaining("currency");
        executeWithForeignKeys("UPDATE translation_attempt SET reservation_id = NULL WHERE run_id = " + runId);
        assertThatThrownBy(() -> executeWithForeignKeys("INSERT INTO accounting_event (reservation_id, sequence,"
                + " kind, amount_minor, currency, attempt_run_id, attempt_position, attempt_sequence,"
                + " attempt_operation, recorded_at) VALUES ('res-1', 1, 'RESERVE', 1000, 'USD', " + runId
                + ", 1, 1, 'TRANSLATE', 'now')"))
                .isInstanceOf(SQLException.class).hasMessageContaining("not bound");
    }

    @Test
    void upgradeFromV004AppliesV005PreservingExistingRows() throws SQLException {
        Plan plan = createPlan();
        List<String> before = TestImports.rows(workspace, "SELECT plan_id || ':' || plan_digest || ':' || item_count"
                + " FROM translation_plan ORDER BY plan_id");
        TestImports.execute(workspace, "DROP TABLE usage_event");
        TestImports.execute(workspace, "DROP TABLE accounting_event");
        TestImports.execute(workspace, "DROP TABLE active_translation");
        TestImports.execute(workspace, "DROP TABLE translation_candidate");
        TestImports.execute(workspace, "DROP TABLE translation_attempt");
        TestImports.execute(workspace, "DROP TABLE work_item");
        TestImports.execute(workspace, "DROP TABLE translation_run");
        TestImports.execute(workspace, "DROP TABLE budget_ledger_projection");
        TestImports.execute(workspace, "DROP TABLE budget_reservation");
        TestImports.execute(workspace, "DROP TABLE glossary_resolution");
        TestImports.execute(workspace, "DELETE FROM schema_migration WHERE version >= 5");

        TestMemory.STORAGE.openRunForWrite(workspace).close();

        assertThat(TestImports.rows(workspace, "SELECT version || ':' || name || ':' || length(sha256)"
                + " FROM schema_migration WHERE version >= 5")).containsExactly("5:execution:64",
                        "6:execution_indexes:64");
        assertThat(TestImports.rows(workspace, "PRAGMA foreign_key_check")).isEmpty();
        assertThat(TestImports.rows(workspace, "SELECT plan_id || ':' || plan_digest || ':' || item_count"
                + " FROM translation_plan ORDER BY plan_id")).isEqualTo(before);
    }

    private void executeWithForeignKeys(String sql) throws SQLException {
        try (Connection connection = new SqliteWorkspace(TestImports.CLOCK).openForWrite(workspace);
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private void assertForeignKeyViolation(String sql) {
        assertThatThrownBy(() -> executeWithForeignKeys(sql)).isInstanceOf(SQLException.class)
                .hasMessageContaining("FOREIGN KEY");
    }
}
