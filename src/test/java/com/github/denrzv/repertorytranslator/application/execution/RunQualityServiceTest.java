package com.github.denrzv.repertorytranslator.application.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.quality.QualityFlag;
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
import org.junit.jupiter.api.io.TempDir;

/** Bounded quality report totals, code occurrences and sample order. */
class RunQualityServiceTest {

    private static final int CANDIDATES = 25;

    @TempDir
    Path dir;

    private Path workspace;

    @BeforeEach
    void setUp() {
        workspace = dir.resolve("ws");
    }

    private static String rowKey(int index) {
        return index < 10 ? "r0" + index : "r" + index;
    }

    private static String row(String dataset, int index) {
        String key = rowKey(index);
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + index
                + "\", \"chapterId\": 5, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"Pain, left side\"}";
    }

    private void execute(String sql) throws SQLException {
        TestImports.execute(workspace, sql);
    }

    private long flaggedRun() throws Exception {
        StringBuilder jsonl = new StringBuilder();
        for (int i = 1; i <= CANDIDATES; i++) {
            jsonl.append(row("quality", i)).append("\n");
        }
        Path input = dir.resolve("quality.jsonl");
        Files.writeString(input, jsonl.toString());
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "quality", input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        PlanService.Created plan = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
                new JsonProfileReader(), new JsonReportCodec()).create(new PlanRequest("quality", null,
                        PlanRequest.Filters.none(false), null, false, null, null, null, null, null, null, workspace));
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
        orchestrator.execute(workspace, started.runId(), new OptIn(ProviderName.MOCK, plan.planId(),
                plan.plan().digest(), EnumSet.of(Operation.TRANSLATE)));
        long runId = started.runId();
        execute("UPDATE translation_candidate SET target_text = 'боль справа' WHERE run_id = " + runId);
        execute("UPDATE translation_candidate SET target_text = 'боль справа, 5 часов' WHERE run_id = " + runId
                + " AND row_key = 'r05'");
        return runId;
    }

    private RunQualityService service() {
        return new RunQualityService(new RunCandidateReview(TestMemory.STORAGE, new JsonExecutionContextCodec()));
    }

    @Test
    void reportsBoundedSampleAndCodeOccurrencesIndependentlyOfLimit() throws Exception {
        long runId = flaggedRun();
        List<Long> exportOrder = TestImports.rowsUnchecked(workspace,
                "SELECT candidate_id FROM translation_candidate WHERE run_id = " + runId
                        + " ORDER BY row_key, candidate_id").stream().map(Long::parseLong).toList();
        long twoCodeCandidate = Long.parseLong(TestImports.rowsUnchecked(workspace,
                "SELECT candidate_id FROM translation_candidate WHERE run_id = " + runId
                        + " AND row_key = 'r05'").getFirst());

        RunQualityService.Report report = service().report(workspace, runId, RunQualityService.DEFAULT_LIMIT);
        RunQualityService.Report zero = service().report(workspace, runId, 0);

        assertThat(report.checked()).isEqualTo(CANDIDATES);
        assertThat(report.flagged()).isEqualTo(CANDIDATES);
        assertThat(report.sampleLimit()).isEqualTo(RunQualityService.DEFAULT_LIMIT);
        assertThat(report.byCode()).containsOnlyKeys(QualityFlag.values());
        assertThat(report.byCode().get(QualityFlag.SIDE)).isEqualTo(25);
        assertThat(report.byCode().get(QualityFlag.NUMBER)).isEqualTo(1);
        assertThat(report.byCode().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(26);
        assertThat(report.sample()).hasSize(20);
        assertThat(report.sample()).extracting(RunQualityService.Sample::candidateId)
                .containsExactlyElementsOf(exportOrder.subList(0, 20));
        assertThat(report.sample()).filteredOn(sample -> sample.candidateId() == twoCodeCandidate)
                .singleElement().satisfies(sample -> assertThat(sample.flags())
                        .containsExactly(QualityFlag.NUMBER, QualityFlag.SIDE));
        assertThat(zero.sample()).isEmpty();
        assertThat(zero.sampleLimit()).isZero();
        assertThat(zero.checked()).isEqualTo(report.checked());
        assertThat(zero.flagged()).isEqualTo(report.flagged());
        assertThat(zero.byCode()).isEqualTo(report.byCode());
        assertThat(zero.status()).isEqualTo(report.status());
    }

    @Test
    void rejectsLimitOutsideRangeBeforeReadingTheWorkspace() {
        RunQualityService service = service();
        Path missing = dir.resolve("missing");

        assertThatThrownBy(() -> service.report(missing, 1, RunQualityService.MAX_LIMIT + 1))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("limit");
        assertThatThrownBy(() -> service.report(missing, 1, -1))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("limit");
    }
}
