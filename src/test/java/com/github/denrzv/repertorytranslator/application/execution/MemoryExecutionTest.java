package com.github.denrzv.repertorytranslator.application.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceLock;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Groups 6–7: local MEMORY candidate application, evidence revalidation, memory-only isolation and locking. */
class MemoryExecutionTest {

    @TempDir
    Path workspace;

    private final RecordingCredentials credentials = new RecordingCredentials();

    private void memoryFixtures() {
        TestMemory.importMemoryFixture("mem-a", workspace, ProviderPlans.PERMITTED,
                "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", workspace);
        TestMemory.importMemoryFixture("mem-b", workspace, ProviderPlans.PERMITTED);
    }

    private PlanService.Created createMemoryOnlyPlan() {
        return new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec()).create(new PlanRequest("mem-b", null, PlanRequest.Filters.none(false), null,
                true, null, null, null, null, null, null, workspace));
    }

    private RunOrchestrator orchestrator() {
        ProviderFactory factory = (name, settings) -> {
            if (name != ProviderName.MOCK) {
                throw new AssertionError("memory-only execution must not create external provider " + name);
            }
            return new MockProvider(settings.dispatch());
        };
        return new RunOrchestrator(TestMemory.STORAGE, TestMemory.STORAGE, TestMemory.STORAGE, factory,
                new JsonProfileReader(), new JsonProviderSettingsReader(), new JsonExecutionContextCodec(),
                credentials, TestImports.CLOCK);
    }

    private ResumeService service(RunOrchestrator orchestrator) {
        return new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, orchestrator);
    }

    private RunOrchestrator.Started startMemoryOnly(long planId, ResumeService service) {
        return service.start(new RunOrchestrator.StartRequest(planId, null, ProviderName.MOCK, null, null,
                workspace));
    }

    private List<String> rows(String sql) {
        return TestImports.rowsUnchecked(workspace, sql);
    }

    @Test
    void memoryOnlyRunAppliesMemoryLocallyWithProvenanceAndStaysOffline() {
        memoryFixtures();
        PlanService.Created created = createMemoryOnlyPlan();
        RunOrchestrator orchestrator = orchestrator();
        ResumeService service = service(orchestrator);
        RunOrchestrator.Started started = startMemoryOnly(created.planId(), service);
        String suppliedBefore = String.join("\n",
                rows("SELECT snapshot_id || '|' || row_key || '|' || COALESCE(supplied_ru, '') FROM source_rubric"
                        + " ORDER BY snapshot_id, row_key"));

        RunOrchestrator.ExecutionReport report = service.resume(workspace, started.runId(), null);

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isZero();
        assertThat(credentials.reads()).isZero();
        assertThat(rows("SELECT count(*) FROM budget_reservation")).containsExactly("0");
        assertThat(rows("SELECT kind || '|' || state || '|' || COALESCE(terminal_reason, 'null') FROM work_item"
                + " WHERE run_id = " + started.runId() + " ORDER BY position"))
                .anyMatch(row -> row.startsWith("APPLY|SUCCEEDED|"))
                .anyMatch(row -> row.equals("UNMATCHED|FAILED|UNMATCHED"));
        List<String> candidates = rows("SELECT origin || '|' || quality || '|' || COALESCE(provider, 'null') || '|'"
                + " || COALESCE(request_id, 'null') || '|' || COALESCE(attempt_sequence, 'null') || '|'"
                + " || COALESCE(contract_version, 'null') || '|' || COALESCE(settings_fingerprint, 'null') || '|'"
                + " || evidence_json FROM translation_candidate WHERE run_id = " + started.runId()
                + " ORDER BY candidate_id");
        assertThat(candidates).isNotEmpty().allSatisfy(row -> assertThat(row)
                .startsWith("MEMORY|IMPORTED_UNVERIFIED|null|null|null|null|null|").contains("[\""));
        List<String> provenance = rows("SELECT s.dataset_id || '|' || c.row_key || '|' || r.source_text || '|'"
                + " || c.target_text FROM translation_candidate c"
                + " JOIN translation_run run ON run.run_id = c.run_id"
                + " JOIN dataset_snapshot s ON s.snapshot_id = c.snapshot_id"
                + " JOIN source_rubric r ON r.snapshot_id = c.snapshot_id AND r.row_key = c.row_key"
                + " JOIN plan_item p ON p.plan_id = run.plan_id AND p.snapshot_id = c.snapshot_id"
                + " AND p.row_key = c.row_key AND p.effective_input_id = c.effective_input_id"
                + " AND p.unit_id = c.unit_id AND p.route = 'MEMORY' AND p.reuse_text = c.target_text"
                + " WHERE c.run_id = " + started.runId() + " ORDER BY c.row_key");
        assertThat(provenance).hasSize(candidates.size()).allSatisfy(row -> assertThat(row).startsWith("mem-b|"));
        assertThat(provenance).anyMatch(row -> row.endsWith("|Sleep|Сон"));
        assertThat(rows("SELECT count(*) FROM translation_candidate")).isEqualTo(
                List.of(Integer.toString(candidates.size())));
        assertThat(rows("SELECT count(*) FROM active_translation WHERE run_id = " + started.runId()))
                .containsExactly(Integer.toString(candidates.size()));
        assertThat(rows("SELECT DISTINCT quality FROM memory_evidence")).containsExactly("IMPORTED_UNVERIFIED");
        assertThat(String.join("\n", rows("SELECT snapshot_id || '|' || row_key || '|'"
                + " || COALESCE(supplied_ru, '') FROM source_rubric ORDER BY snapshot_id, row_key")))
                .isEqualTo(suppliedBefore);

        RunOrchestrator.ExecutionReport repeated = service.resume(workspace, started.runId(), null);
        assertThat(repeated.state()).isEqualTo(RunState.COMPLETED);
        assertThat(rows("SELECT count(*) FROM translation_candidate")).isEqualTo(
                List.of(Integer.toString(candidates.size())));
    }

    @Test
    void rejectedOrInvalidatedEvidenceBlocksLocalApplyAndRecordsStaleReason() {
        memoryFixtures();
        PlanService.Created created = createMemoryOnlyPlan();
        List<String> evidence = rows("SELECT evidence_id FROM memory_evidence ORDER BY evidence_id");
        assertThat(evidence).isNotEmpty();
        evidence.forEach(id -> TestMemory.decide(DecisionKind.REJECT, id, "rejected after planning", false,
                workspace));
        RunOrchestrator orchestrator = orchestrator();
        ResumeService service = service(orchestrator);
        RunOrchestrator.Started started = startMemoryOnly(created.planId(), service);

        RunOrchestrator.ExecutionReport report = service.resume(workspace, started.runId(), null);

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(rows("SELECT count(*) FROM translation_candidate")).containsExactly("0");
        assertThat(rows("SELECT count(*) FROM active_translation")).containsExactly("0");
        assertThat(rows("SELECT kind || '|' || state || '|' || terminal_reason FROM work_item WHERE run_id = "
                + started.runId() + " ORDER BY position"))
                .anyMatch(row -> row.equals("APPLY|STALE|MEMORY_EVIDENCE_NOT_ACTIVE"))
                .anyMatch(row -> row.equals("UNMATCHED|FAILED|UNMATCHED"));
    }

    @Test
    void resumeRefusesWhenWorkspaceLockIsHeldAndSucceedsAfterRelease() {
        memoryFixtures();
        PlanService.Created created = createMemoryOnlyPlan();
        RunOrchestrator orchestrator = orchestrator();
        ResumeService service = service(orchestrator);
        RunOrchestrator.Started started = startMemoryOnly(created.planId(), service);

        try (WorkspaceLock held = new LocalWorkspaceGuard().lock(workspace)) {
            assertThat(held).isNotNull();
            assertThatThrownBy(() -> service.resume(workspace, started.runId(), null))
                    .isInstanceOf(WorkspaceRejected.class).hasMessageContaining("workspace is in use");
        }
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId() + " ORDER BY position"))
                .allMatch(state -> state.equals("PENDING"));

        RunOrchestrator.ExecutionReport report = service.resume(workspace, started.runId(), null);
        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(rows("SELECT count(*) FROM translation_candidate")).isNotEmpty()
                .noneMatch(count -> count.equals("0"));
    }
}
