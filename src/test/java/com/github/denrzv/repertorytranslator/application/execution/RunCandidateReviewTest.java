package com.github.denrzv.repertorytranslator.application.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonlRunExportWriter;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Structural integrity of successful candidates on the run read path. */
class RunCandidateReviewTest {

    private static final String MOCK_TARGET = "MOCK[";

    @TempDir
    Path dir;

    private Path workspace;

    @BeforeEach
    void setUp() {
        workspace = dir.resolve("ws");
    }

    private record Plan(long planId, String digest) {
    }

    private record CandidateInfo(long id, int planPosition, String rowKey, String unitId, String effectiveInputId) {
    }

    private static String row(String dataset, String key, String id, String parent, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\""
                + (parent == null ? "" : ", \"parentId\": \"" + parent + "\"")
                + ", \"chapterId\": 5, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"" + text + "\"}";
    }

    private void importRows(String dataset, String... rows) throws Exception {
        Path input = dir.resolve(dataset + ".jsonl");
        Files.writeString(input, String.join("\n", rows) + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", dataset, input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
    }

    private Plan createPlan(String dataset, boolean memoryOnly) {
        PlanService.Created created = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
                new JsonProfileReader(), new JsonReportCodec()).create(new PlanRequest(dataset, null,
                        PlanRequest.Filters.none(false), null, memoryOnly, null, null, null, null, null, null,
                        workspace));
        return new Plan(created.planId(), created.plan().digest());
    }

    private RunOrchestrator orchestrator() {
        ProviderFactory factory = (name, settings) -> {
            if (name != ProviderName.MOCK) {
                throw new AssertionError("the mock test workspace must not create provider " + name);
            }
            return new MockProvider(settings.dispatch());
        };
        return new RunOrchestrator(TestMemory.STORAGE, TestMemory.STORAGE, TestMemory.STORAGE, factory,
                new JsonProfileReader(), new JsonProviderSettingsReader(), new JsonExecutionContextCodec(),
                new RecordingCredentials(), TestImports.CLOCK);
    }

    private long executeMockRun(Plan plan) {
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(plan.planId(), null,
                ProviderName.MOCK, null, null, workspace));
        orchestrator.execute(workspace, started.runId(), new OptIn(ProviderName.MOCK, plan.planId(), plan.digest(),
                EnumSet.of(Operation.TRANSLATE)));
        return started.runId();
    }

    private RunCandidateReview.Review review(long runId) {
        return new RunCandidateReview(TestMemory.STORAGE, new JsonExecutionContextCodec()).review(workspace, runId);
    }

    private List<CandidateInfo> candidates(long runId) {
        return TestImports.rowsUnchecked(workspace, "SELECT candidate_id || '|' || position || '|' || row_key || '|'"
                + " || unit_id || '|' || effective_input_id FROM translation_candidate WHERE run_id = " + runId
                + " ORDER BY position, candidate_id").stream().map(RunCandidateReviewTest::candidateInfo).toList();
    }

    private static CandidateInfo candidateInfo(String row) {
        String[] parts = row.split("\\|");
        return new CandidateInfo(Long.parseLong(parts[0]), Integer.parseInt(parts[1]), parts[2], parts[3], parts[4]);
    }

    private void execute(String sql) throws SQLException {
        TestImports.execute(workspace, sql);
    }

    private long baseRun() throws Exception {
        importRows("review", row("review", "a", "1", null, "Sleep"), row("review", "b", "2", null, "Head"));
        return executeMockRun(createPlan("review", false));
    }

    private void assertRejected(long runId, String expectedFragment) {
        assertThatThrownBy(() -> review(runId)).isInstanceOf(InputRejected.class)
                .hasMessageContaining(expectedFragment)
                .hasMessageNotContaining("Sleep")
                .hasMessageNotContaining("Head")
                .hasMessageNotContaining(MOCK_TARGET);
    }

    @Test
    void acceptsSharedInputFanOutAndReturnsBothRowsSeparately() throws Exception {
        importRows("fanout", row("fanout", "root", "1", null, "Sleep"),
                row("fanout", "c1", "2", "1", "waking"), row("fanout", "c2", "3", "1", "waking"));
        Plan plan = createPlan("fanout", false);
        long runId = executeMockRun(plan);

        RunCandidateReview.Review review = review(runId);

        assertThat(review.candidates()).hasSize(3);
        List<RunCandidateReview.ReviewedCandidate> shared = review.candidates().stream()
                .filter(entry -> entry.candidate().rowKey().equals("c1") || entry.candidate().rowKey().equals("c2"))
                .toList();
        assertThat(shared).hasSize(2);
        assertThat(shared.get(0).candidate().effectiveInputId())
                .isEqualTo(shared.get(1).candidate().effectiveInputId());
        assertThat(shared).allSatisfy(entry -> {
            assertThat(entry.unit().sourceLanguage()).isEqualTo("en");
            assertThat(entry.unit().sourceText()).isEqualTo("waking");
            assertThat(entry.unit().context()).containsExactly("Sleep");
        });
        assertThat(review.status().candidateCount()).isEqualTo(3);
        assertThat(review.status().partialCoverage()).isFalse();

        Path outputDir = Files.createDirectory(dir.resolve("out-fanout"));
        Path output = outputDir.resolve("results.jsonl");
        RunExportService.ExportResult exported = new RunExportService(
                new RunCandidateReview(TestMemory.STORAGE, new JsonExecutionContextCodec()),
                new JsonlRunExportWriter()).export(workspace, runId, output);

        assertThat(exported.exported()).isEqualTo(3);
        List<String> lines = Files.readAllLines(output);
        assertThat(lines).hasSize(3).anyMatch(line -> line.contains("\"rowKey\":\"c1\""))
                .anyMatch(line -> line.contains("\"rowKey\":\"c2\""));
    }

    @Test
    @Timeout(15)
    void acceptsLargeSharedInputFanOutInLinearTime() throws Exception {
        int count = 2_000;
        String[] rows = new String[count];
        for (int i = 1; i <= count; i++) {
            rows[i - 1] = row("large-fanout", "r" + i, Integer.toString(i), null, "Sleep");
        }
        importRows("large-fanout", rows);
        Plan plan = createPlan("large-fanout", false);
        long runId = executeMockRun(plan);

        RunCandidateReview.Review review = review(runId);

        assertThat(review.candidates()).hasSize(count);
        assertThat(review.candidates().stream().map(entry -> entry.candidate().effectiveInputId()).distinct().count())
                .isEqualTo(1);
        assertThat(review.status().candidateCount()).isEqualTo(count);
    }

    @Test
    void acceptsMixedRunAndKeepsStatusAccountingUnchanged() throws Exception {
        TestMemory.importMemoryFixture("mem-a", workspace, ProviderPlans.PERMITTED,
                "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", workspace);
        TestMemory.importMemoryFixture("mem-b", workspace, ProviderPlans.PERMITTED);
        PlanService.Created created = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
                new JsonProfileReader(), new JsonReportCodec()).create(new PlanRequest("mem-b", null,
                        PlanRequest.Filters.none(false), null, true, null, null, null, null, null, null, workspace));
        ResumeService service = new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, orchestrator());
        RunOrchestrator.Started started = service.start(new RunOrchestrator.StartRequest(created.planId(), null,
                ProviderName.MOCK, null, null, workspace));
        service.resume(workspace, started.runId(), null);
        long runId = started.runId();
        List<String> failed = TestImports.rowsUnchecked(workspace, "SELECT position FROM work_item WHERE run_id = "
                + runId + " AND state = 'FAILED' ORDER BY position");
        assertThat(failed).hasSizeGreaterThanOrEqualTo(2);
        int pending = Integer.parseInt(failed.getLast());
        execute("UPDATE work_item SET state = 'PENDING', terminal_reason = NULL WHERE run_id = " + runId
                + " AND position = " + pending);

        RunCandidateReview.Review review = review(runId);
        RunStatusService.Status status = new RunStatusService(TestMemory.STORAGE).status(runId, workspace);

        assertThat(review.status()).isEqualTo(status);
        assertThat(review.status().byState().get("SUCCEEDED")).isPositive();
        assertThat(review.status().byState().get("FAILED")).isPositive();
        assertThat(review.status().byState().get("PENDING")).isEqualTo(1);
        assertThat(review.status().failures()).isNotEmpty();
        assertThat(review.candidates()).isNotEmpty()
                .allSatisfy(entry -> assertThat(entry.unit().sourceText()).isNotBlank());
    }

    @Test
    void rejectsCandidateBoundToAnotherRowsEffectiveInput() throws Exception {
        long runId = baseRun();
        List<CandidateInfo> candidates = candidates(runId);

        execute("UPDATE translation_candidate SET effective_input_id = '" + candidates.get(1).effectiveInputId()
                + "' WHERE candidate_id = " + candidates.get(0).id());

        assertRejected(runId, "candidate " + candidates.get(0).id() + " effectiveInputId");
    }

    @Test
    void rejectsCandidateBoundToAnotherRowsUnit() throws Exception {
        long runId = baseRun();
        List<CandidateInfo> candidates = candidates(runId);

        execute("UPDATE translation_candidate SET unit_id = '" + candidates.get(1).unitId()
                + "' WHERE candidate_id = " + candidates.get(0).id());

        assertRejected(runId, "candidate " + candidates.get(0).id() + " unitId");
    }

    @Test
    void rejectsCandidateWithoutASourceRow() throws Exception {
        long runId = baseRun();
        CandidateInfo candidate = candidates(runId).getFirst();

        execute("DELETE FROM source_rubric WHERE row_key = '" + candidate.rowKey() + "' AND snapshot_id ="
                + " (SELECT snapshot_id FROM translation_candidate WHERE candidate_id = " + candidate.id() + ")");

        assertRejected(runId, "candidate " + candidate.id() + " has no source row");
    }

    @Test
    void rejectsBlankTargetText() throws Exception {
        long runId = baseRun();
        long candidateId = candidates(runId).getFirst().id();

        execute("UPDATE translation_candidate SET target_text = '   ' WHERE candidate_id = " + candidateId);

        assertRejected(runId, "candidate " + candidateId + " has a blank targetText");
    }

    @Test
    void rejectsDuplicateCandidateForOnePlanPosition() throws Exception {
        long runId = baseRun();
        CandidateInfo candidate = candidates(runId).getFirst();

        execute("INSERT INTO translation_candidate (plan_id, plan_digest, run_id, position, origin,"
                + " attempt_sequence, operation, request_id, provider, contract_version, settings_fingerprint,"
                + " model_type, effective_input_id, unit_id, snapshot_id, row_key, target_text, quality,"
                + " evidence_json, created_at) SELECT plan_id, plan_digest, run_id, position, origin,"
                + " attempt_sequence, operation, request_id, provider, contract_version, settings_fingerprint,"
                + " model_type, effective_input_id, unit_id, snapshot_id, row_key, target_text, quality,"
                + " evidence_json, created_at FROM translation_candidate WHERE candidate_id = " + candidate.id());

        assertRejected(runId, "duplicate candidate for plan position " + candidate.planPosition());
    }

    @Test
    void rejectsMissingCandidateForSucceededWorkItem() throws Exception {
        long runId = baseRun();
        CandidateInfo candidate = candidates(runId).getFirst();

        execute("UPDATE translation_candidate SET quality = 'FAILED' WHERE candidate_id = " + candidate.id());

        assertRejected(runId, "missing candidate for plan position " + candidate.planPosition());
    }

    @Test
    void rejectsCandidateOnNonSucceededWorkItem() throws Exception {
        long runId = baseRun();
        long candidateId = candidates(runId).getFirst().id();

        execute("UPDATE work_item SET state = 'FAILED', terminal_reason = 'TEST' WHERE run_id = " + runId);

        assertRejected(runId, "candidate " + candidateId + " work item position 1 is not a SUCCEEDED work item");
    }

    @Test
    void rejectsWrongRequestIdAndPlanBinding() throws Exception {
        long runId = baseRun();
        long candidateId = candidates(runId).getFirst().id();

        execute("UPDATE translation_candidate SET request_id = 'rq-wrong' WHERE candidate_id = " + candidateId);

        assertRejected(runId, "candidate " + candidateId + " requestId");

        execute("UPDATE translation_candidate SET request_id = (SELECT request_id FROM translation_candidate"
                + " WHERE candidate_id <> " + candidateId + " LIMIT 1) WHERE candidate_id = " + candidateId);
        execute("UPDATE translation_candidate SET plan_digest = '" + "b".repeat(64) + "' WHERE candidate_id = "
                + candidateId);

        assertRejected(runId, "candidate " + candidateId + " plan binding");
    }

    @Test
    void rejectsLivePlanBindingMismatches() throws Exception {
        long runId = baseRun();
        importRows("other", row("other", "a", "1", null, "Sleep"), row("other", "b", "2", null, "Head"));
        List<CandidateInfo> candidates = candidates(runId);
        CandidateInfo first = candidates.getFirst();
        CandidateInfo second = candidates.get(1);
        long planId = Long.parseLong(TestImports.rowsUnchecked(workspace,
                "SELECT plan_id FROM translation_run WHERE run_id = " + runId).getFirst());
        long otherSnapshot = Long.parseLong(TestImports.rowsUnchecked(workspace,
                "SELECT snapshot_id FROM dataset_snapshot WHERE dataset_id = 'other'").getFirst());
        byte[] valid = Files.readAllBytes(workspace.resolve("workspace.sqlite"));
        String where = " WHERE plan_id = " + planId + " AND row_key = '" + first.rowKey() + "'";
        List<String> corruptions = List.of(
                "DELETE FROM plan_item" + where,
                "UPDATE plan_item SET snapshot_id = " + otherSnapshot + where,
                "UPDATE plan_item SET unit_id = '" + second.unitId() + "'" + where,
                "UPDATE plan_item SET effective_input_id = '" + second.effectiveInputId() + "'" + where,
                "UPDATE plan_item SET position = 99" + where);
        for (String corruption : corruptions) {
            Files.write(workspace.resolve("workspace.sqlite"), valid);
            execute(corruption);

            assertRejected(runId, "candidate " + first.id() + " live plan binding");
        }
    }

    @Test
    void rejectsContextWithBadDigestOrMalformedContent() throws Exception {
        long runId = baseRun();

        execute("UPDATE translation_run SET context_digest = '" + "b".repeat(64) + "' WHERE run_id = " + runId);

        assertRejected(runId, "the stored run data failed validation");

        String malformed = "{\"format\":\"execution-context-v1\"}";
        execute("UPDATE translation_run SET context_json = '" + malformed + "', context_digest = '"
                + ExecutionContext.sha256(malformed) + "' WHERE run_id = " + runId);

        assertRejected(runId, "cannot be decoded");
    }
}
