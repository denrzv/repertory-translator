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
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** V005, staged run writes, staging invisibility, foreign keys and recovery (design D11). */
class SqliteRunStoreTest {

    private static final Path TREE = Path.of("src/test/resources/planning/plan-tree.jsonl");
    private static final String PLAN = "plan";
    private static final String DIGEST = "a".repeat(64);

    @TempDir
    Path workspace;

    private final PlanService service = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
            new JsonProfileReader(), new JsonReportCodec());

    private static Run run(long planId) {
        return new Run(planId, DIGEST, ProviderName.MOCK, "{}", DIGEST, "mock-v1", 4, 3, "retry-v1", 0, 0, DIGEST,
                RunState.ACTIVE);
    }

    private static ExecutionContext context(long planId) {
        return new ExecutionContext(planId, DIGEST, "{\"requests\":[]}", DIGEST);
    }

    private static PlanRequest request(Path workspace, String dataset) {
        return new PlanRequest(dataset, null, new PlanRequest.Filters(false, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of()), null, false, null, null, null, null, null,
                null, workspace);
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
        TestImports.importFile("jsonl", PLAN, TREE, workspace);
        long planId = service.create(request(workspace, PLAN)).planId();

        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            long runId = runs.stage(run(planId), context(planId));
            runs.writeWorkItems(runId,
                    List.of(new WorkItem(1, WorkItemKind.DISPATCH, "rq-1", WorkItemState.PENDING)));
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
        TestImports.importFile("jsonl", PLAN, TREE, workspace);
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            assertThatThrownBy(() -> runs.stage(run(999L), context(999L))).isInstanceOf(IllegalStateException.class);
        }
    }
}
