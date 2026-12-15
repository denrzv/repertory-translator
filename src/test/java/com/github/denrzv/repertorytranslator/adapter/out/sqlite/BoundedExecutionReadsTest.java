package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.application.execution.RunOrchestrator;
import com.github.denrzv.repertorytranslator.application.execution.RunQueries;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.PlanContextLoader;
import com.github.denrzv.repertorytranslator.application.provider.PlanDispatchContext;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.domain.execution.ActiveSelection;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Group 4 performance corrections: targeted context reads, individual work items and bounded selection history. */
class BoundedExecutionReadsTest {

    @TempDir
    Path workspace;

    @TempDir
    Path data;

    @Test
    void targetedAuthorizationReadsOnlyRequestItemsAndReferencedGlossaryEntries() throws Exception {
        int rows = 80;
        StringBuilder jsonl = new StringBuilder(row("large", "root", "1", null, "pain")).append("\n");
        for (int i = 1; i < rows; i++) {
            jsonl.append(row("large", "r" + i, Integer.toString(i + 1), "1", "pain child " + i)).append("\n");
        }
        Path input = data.resolve("large.jsonl");
        Files.writeString(input, jsonl.toString());
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "large", input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        for (int i = 0; i < 25; i++) {
            ProviderPlans.approve(workspace, "unrelated" + i, "перевод" + i);
        }
        ProviderPlans.approve(workspace, "pain", "боль");
        PlanService.Created created = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec())
                .create(new PlanRequest("large", null, new PlanRequest.Filters(false, List.of(), List.of(), List.of(),
                        List.of(), List.of(), List.of(), List.of(), List.of()), null, false, null, null, null, null,
                        null, null, workspace));

        try (Connection connection = new SqliteWorkspace(TestImports.CLOCK).openForRead(workspace)) {
            TableReadCounter counter = new TableReadCounter(connection);
            SqliteProviderQueries queries = new SqliteProviderQueries(counter.proxy());
            PlanDispatchContext context = new PlanContextLoader(new JsonProfileReader())
                    .load(queries, created.planId(), List.of(1)).orElseThrow();

            assertThat(context.items()).hasSize(1);
            assertThat(context.items().getFirst().item().input().glossary()).isNotEmpty();
            assertThat(counter.rows("plan_item")).as("only the requested plan item is read").isEqualTo(1);
            assertThat(counter.rows("glossary_entry"))
                    .as("only the glossary entries referenced by the request are read").isEqualTo(1);
        }
    }

    @Test
    void workItemLookupsAndStateChecksReadBoundedRows() throws Exception {
        int count = 100;
        List<String> requests = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            requests.add("rq-" + (i + 1));
        }
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, requests);
        TestImports.execute(workspace, "UPDATE work_item SET state = 'SUCCEEDED' WHERE run_id = " + seed.runId()
                + " AND position <> 50");

        try (Connection connection = new SqliteWorkspace(TestImports.CLOCK).openForWrite(workspace)) {
            connection.setAutoCommit(false);
            TableReadCounter counter = new TableReadCounter(connection);
            SqliteRunTransactionRepository repository = new SqliteRunTransactionRepository(counter.proxy());

            WorkItem item = repository.workItem(seed.runId(), 50).orElseThrow();
            assertThat(item.position()).isEqualTo(50);
            assertThat(item.state()).isEqualTo(WorkItemState.PENDING);
            assertThat(counter.rows("work_item")).isEqualTo(1);

            counter.reset();
            assertThat(repository.pendingDispatchWorkItems(seed.runId())).extracting(WorkItem::position)
                    .containsExactly(50);
            assertThat(counter.rows("work_item")).isEqualTo(1);

            counter.reset();
            assertThat(repository.hasNonTerminalWorkItem(seed.runId())).isTrue();
            assertThat(counter.rows("work_item")).isLessThanOrEqualTo(1);

            counter.reset();
            assertThat(repository.hasUnresolvedWorkItem(seed.runId())).isFalse();
            assertThat(counter.rows("work_item")).isLessThanOrEqualTo(1);
            connection.rollback();
        }
    }

    @Test
    void selectionHistoryQueriesUseTheRunScopedIndexAndReadBoundedRows() throws Exception {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        long snapshotId = Long.parseLong(TestImports.rows(workspace,
                "SELECT snapshot_id FROM dataset_snapshot ORDER BY snapshot_id LIMIT 1").getFirst());
        long newRun;
        try (Connection connection = new SqliteWorkspace(TestImports.CLOCK).openForWrite(workspace)) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO translation_run (plan_id, plan_digest, provider, settings_json,"
                        + " settings_fingerprint, contract_version, status, state, concurrency, max_attempts,"
                        + " retry_policy_identity, memory_revision, glossary_version, profile_digest, context_json,"
                        + " context_digest, created_at) SELECT plan_id, plan_digest, provider, settings_json,"
                        + " settings_fingerprint, contract_version, 'PUBLISHED', state, concurrency, max_attempts,"
                        + " retry_policy_identity, memory_revision, glossary_version, profile_digest, context_json,"
                        + " context_digest, created_at FROM translation_run WHERE run_id = " + seed.runId(),
                        Statement.RETURN_GENERATED_KEYS);
                try (java.sql.ResultSet keys = statement.getGeneratedKeys()) {
                    keys.next();
                    newRun = keys.getLong(1);
                }
            }
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO active_translation (snapshot_id,"
                    + " row_key, target_language, sequence, candidate_id, run_id, selected_at)"
                    + " VALUES (?, 'a', 'ru', ?, NULL, ?, '2026-12-14T10:00:00Z')")) {
                for (int sequence = 1; sequence <= 100; sequence++) {
                    insert.setLong(1, snapshotId);
                    insert.setInt(2, sequence);
                    insert.setLong(3, seed.runId());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            TableReadCounter counter = new TableReadCounter(connection);
            SqliteCandidateRepository candidates = new SqliteCandidateRepository(counter.proxy());
            assertThat(candidates.nextSelectionSequence(snapshotId, new RowKey("a"), "ru")).isEqualTo(101);
            assertThat(counter.rows("active_translation")).isEqualTo(1);

            counter.reset();
            ActiveSelection selection = new ActiveSelection(snapshotId, new RowKey("a"), "ru", 101, null, newRun,
                    Instant.parse("2026-12-14T10:00:00Z"));
            candidates.select(selection);
            assertThat(counter.rows("active_translation")).isLessThanOrEqualTo(1);
            counter.reset();
            candidates.select(selection);
            assertThat(counter.rows("active_translation")).isLessThanOrEqualTo(1);
            connection.commit();
        }
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM active_translation")).containsExactly("101");
        assertThat(TestImports.rows(workspace, "EXPLAIN QUERY PLAN SELECT candidate_id FROM active_translation"
                + " WHERE run_id = " + newRun + " AND snapshot_id = " + snapshotId
                + " AND row_key = 'a' AND target_language = 'ru' ORDER BY sequence"))
                .anyMatch(plan -> plan.contains("active_translation_run_row"));
        assertThat(TestImports.rows(workspace, "EXPLAIN QUERY PLAN SELECT position, kind, target_id, state"
                + " FROM work_item WHERE run_id = " + seed.runId()
                + " AND state = 'PENDING' AND kind = 'DISPATCH' ORDER BY position"))
                .anyMatch(plan -> plan.contains("work_item_run_state_kind_position"));
    }

    @Test
    void exportDataUsesConstantStatementsIndependentOfCandidateCount() throws Exception {
        long smallRun = mockRun("small-run", 3);
        long largeRun = mockRun("large-run", 30);

        ExportRead small = exportData(smallRun);
        ExportRead large = exportData(largeRun);

        assertThat(small.candidates()).isEqualTo(3);
        assertThat(large.candidates()).isEqualTo(30);
        assertThat(small.statements()).isEqualTo(large.statements()).isPositive();
        assertThat(TestImports.rowsUnchecked(workspace, "EXPLAIN QUERY PLAN SELECT position, kind FROM work_item"
                + " WHERE run_id = " + largeRun + " AND state = 'SUCCEEDED' ORDER BY position"))
                .anyMatch(plan -> plan.contains("work_item") && plan.contains("USING INDEX"));
    }

    private record ExportRead(int statements, int candidates) {
    }

    private long mockRun(String dataset, int rows) throws Exception {
        StringBuilder jsonl = new StringBuilder();
        for (int i = 1; i <= rows; i++) {
            jsonl.append(row(dataset, "r" + i, Integer.toString(i), null, "label " + i)).append("\n");
        }
        Path input = data.resolve(dataset + ".jsonl");
        Files.writeString(input, jsonl.toString());
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", dataset, input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        ProviderPlans.Stored plan = ProviderPlans.create(dataset, workspace, null);
        ProviderFactory factory = (name, settings) -> {
            if (name != ProviderName.MOCK) {
                throw new AssertionError("the mock test workspace must not create provider " + name);
            }
            return new MockProvider(settings.dispatch());
        };
        RunOrchestrator orchestrator = new RunOrchestrator(TestMemory.STORAGE, TestMemory.STORAGE,
                TestMemory.STORAGE, factory, new JsonProfileReader(), new JsonProviderSettingsReader(),
                new JsonExecutionContextCodec(), new RecordingCredentials(), TestImports.CLOCK);
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(plan.planId(), null,
                ProviderName.MOCK, null, null, workspace));
        orchestrator.execute(workspace, started.runId(), new OptIn(ProviderName.MOCK, plan.planId(), plan.digest(),
                EnumSet.of(Operation.TRANSLATE)));
        return started.runId();
    }

    private ExportRead exportData(long runId) throws SQLException {
        AtomicInteger statements = new AtomicInteger();
        try (Connection connection = new SqliteWorkspace(TestImports.CLOCK).openForRead(workspace)) {
            SqliteRunQueries queries = new SqliteRunQueries(countingStatements(connection, statements));
            RunQueries.ExportData data = queries.exportData(runId).orElseThrow();
            return new ExportRead(statements.get(), data.candidates().size());
        }
    }

    private static Connection countingStatements(Connection delegate, AtomicInteger statements) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    Object result = invoke(delegate, method, args);
                    if ("prepareStatement".equals(method.getName()) && args != null && args.length > 0
                            && args[0] instanceof String) {
                        statements.incrementAndGet();
                    }
                    return result;
                });
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static String row(String dataset, String key, String id, String parent, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\""
                + (parent == null ? "" : ", \"parentId\": \"" + parent + "\"")
                + ", \"chapterId\": 2, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"" + text + "\"}";
    }
}
