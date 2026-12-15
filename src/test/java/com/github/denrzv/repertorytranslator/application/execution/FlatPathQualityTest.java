package com.github.denrzv.repertorytranslator.application.execution;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonlRunExportWriter;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateQuality;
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
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Advisory flat-path flags computed over a reviewed run without changing candidate quality. */
class FlatPathQualityTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @TempDir
    Path dir;

    private Path workspace;

    @BeforeEach
    void setUp() {
        workspace = dir.resolve("ws");
    }

    private static String flatRow(String dataset, String key, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + key
                + "\", \"structure\": \"FLAT_PATH\", \"sourceLanguage\": \"en\", \"sourceText\": \"" + text + "\"}";
    }

    private static String treeRow(String dataset, String key, String id, String parent, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\""
                + (parent == null ? "" : ", \"parentId\": \"" + parent + "\"")
                + ", \"chapterId\": 5, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"" + text + "\"}";
    }

    private void importRows(String dataset, List<String> rows) throws Exception {
        Path input = dir.resolve(dataset + ".jsonl");
        Files.writeString(input, String.join("\n", rows) + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", dataset, input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
    }

    private long runMock(String dataset) {
        PlanService.Created plan = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
                new JsonProfileReader(), new JsonReportCodec()).create(new PlanRequest(dataset, null,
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
        return started.runId();
    }

    private long flatRun(String dataset, List<String> sources) throws Exception {
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            rows.add(flatRow(dataset, "r" + (i + 1), sources.get(i)));
        }
        importRows(dataset, rows);
        return runMock(dataset);
    }

    private void setTarget(long runId, String rowKey, String target) throws SQLException {
        TestImports.execute(workspace, "UPDATE translation_candidate SET target_text = '"
                + target.replace("'", "''") + "' WHERE run_id = " + runId + " AND row_key = '" + rowKey + "'");
    }

    private RunCandidateReview.Review review(long runId) {
        return new RunCandidateReview(TestMemory.STORAGE, new JsonExecutionContextCodec()).review(workspace, runId);
    }

    private static List<QualityFlag> flags(RunCandidateReview.Review review, String rowKey) {
        return review.candidates().stream().filter(entry -> entry.candidate().rowKey().equals(rowKey))
                .findFirst().orElseThrow().qualityFlags();
    }

    private RunQualityService.Report quality(long runId) {
        return new RunQualityService(new RunCandidateReview(TestMemory.STORAGE, new JsonExecutionContextCodec()))
                .report(workspace, runId, RunQualityService.DEFAULT_LIMIT);
    }

    @Test
    void mergedSegmentsScenarioMatchesSpecification() throws Exception {
        long runId = flatRun("merged", List.of("Sleep, deep", "Sleep, chill (mania-a-potu), during",
                "Sleep, dreams, stone lying on him"));
        setTarget(runId, "r1", "Спи крепко");
        setTarget(runId, "r2", "Сон, озноб (mania-a-potu), во время");
        setTarget(runId, "r3", "Сон, сны, камень, лежащий на нём");

        RunCandidateReview.Review review = review(runId);

        assertThat(flags(review, "r1")).contains(QualityFlag.SEGMENTS_MERGED);
        assertThat(flags(review, "r2")).doesNotContain(QualityFlag.SEGMENTS_MERGED);
        assertThat(flags(review, "r3")).doesNotContain(QualityFlag.SEGMENTS_MERGED);
        assertThat(review.candidates()).allMatch(entry ->
                entry.candidate().quality() == CandidateQuality.MACHINE_TRANSLATED);
        assertThat(quality(runId).byCode().get(QualityFlag.SEGMENTS_MERGED)).isEqualTo(1);
    }

    @Test
    void inconsistentHeadingScenarioMatchesSpecification() throws Exception {
        long runId = flatRun("headings", List.of("Sleep, deep", "Sleep, chill", "Sleep, dreams",
                "Sleep, waking, morning", "Sleep, waking, night"));
        setTarget(runId, "r1", "Сон, глубокий");
        setTarget(runId, "r2", "Сон, озноб");
        setTarget(runId, "r3", "Спи, сны");
        setTarget(runId, "r4", "Сон, бодрствование, утро");
        setTarget(runId, "r5", "Сон, пробуждение, ночь");

        RunCandidateReview.Review review = review(runId);
        RunQualityService.Report report = quality(runId);

        assertThat(flags(review, "r1")).isEmpty();
        assertThat(flags(review, "r2")).isEmpty();
        assertThat(flags(review, "r3")).containsExactly(QualityFlag.INCONSISTENT_HEADING);
        assertThat(flags(review, "r4")).isEmpty();
        assertThat(flags(review, "r5")).containsExactly(QualityFlag.INCONSISTENT_HEADING);
        assertThat(report.checked()).isEqualTo(5);
        assertThat(report.flagged()).isEqualTo(2);
        assertThat(report.byCode().get(QualityFlag.INCONSISTENT_HEADING)).isEqualTo(2);
        assertThat(report.byCode().get(QualityFlag.SEGMENTS_MERGED)).isZero();
        assertThat(review.candidates()).allMatch(entry ->
                entry.candidate().quality() == CandidateQuality.MACHINE_TRANSLATED);
    }

    @Test
    void consistentHeadingsAreNotFlagged() throws Exception {
        long runId = flatRun("consistent", List.of("Sleep, waking, morning", "Sleep, waking, night",
                "Sleep, waking, day", "Sleep, deep"));
        setTarget(runId, "r1", "Сон, пробуждение, утро");
        setTarget(runId, "r2", "Сон, пробуждение, ночь");
        setTarget(runId, "r3", "Сон, пробуждение, день");
        setTarget(runId, "r4", "Сон, глубокий");

        RunCandidateReview.Review review = review(runId);

        assertThat(review.candidates()).allSatisfy(entry ->
                assertThat(entry.qualityFlags()).doesNotContain(QualityFlag.INCONSISTENT_HEADING));
        assertThat(quality(runId).byCode().get(QualityFlag.INCONSISTENT_HEADING)).isZero();
    }

    @Test
    void headingTiesChooseLexicographicallySmallestAndMajorityBeatsLexicographic() throws Exception {
        long runId = flatRun("ties", List.of("Vertigo, a", "Vertigo, b", "Vertigo, c",
                "Sleep, deep", "Sleep, chill", "Sleep, dreams"));
        setTarget(runId, "r1", "В, один");
        setTarget(runId, "r2", "А, два");
        setTarget(runId, "r3", "Б, три");
        setTarget(runId, "r4", "Я, глубокий");
        setTarget(runId, "r5", "Я, озноб");
        setTarget(runId, "r6", "А, сны");

        RunCandidateReview.Review review = review(runId);

        assertThat(flags(review, "r1")).containsExactly(QualityFlag.INCONSISTENT_HEADING);
        assertThat(flags(review, "r2")).isEmpty();
        assertThat(flags(review, "r3")).containsExactly(QualityFlag.INCONSISTENT_HEADING);
        assertThat(flags(review, "r4")).isEmpty();
        assertThat(flags(review, "r5")).isEmpty();
        assertThat(flags(review, "r6")).containsExactly(QualityFlag.INCONSISTENT_HEADING);
    }

    @Test
    void treeLabelsAreExemptFromFlatPathFlags() throws Exception {
        importRows("tree-labels", List.of(treeRow("tree-labels", "root", "1", null, "Sleep, waking"),
                treeRow("tree-labels", "child", "2", "1", "waking, night, deep")));
        long runId = runMock("tree-labels");
        setTarget(runId, "root", "Сон");
        setTarget(runId, "child", "Спи");

        RunCandidateReview.Review review = review(runId);

        assertThat(review.candidates()).hasSize(2).allSatisfy(entry -> {
            assertThat(entry.qualityFlags()).doesNotContain(QualityFlag.SEGMENTS_MERGED,
                    QualityFlag.INCONSISTENT_HEADING);
        });
    }

    @Test
    void exportAndQualityCarryNewCodesWithoutChangingQuality() throws Exception {
        long runId = flatRun("export-codes", List.of("Sleep, deep", "Sleep, chill",
                "Sleep, dreams, stone lying on him", "Vertigo, turning"));
        setTarget(runId, "r1", "Сон, глубокий");
        setTarget(runId, "r2", "Спи, озноб");
        setTarget(runId, "r3", "Сон, сны");
        setTarget(runId, "r4", "Головокружение");

        Path output = Files.createDirectory(dir.resolve("out")).resolve("results.jsonl");
        RunExportService.ExportResult result = new RunExportService(
                new RunCandidateReview(TestMemory.STORAGE, new JsonExecutionContextCodec()),
                new JsonlRunExportWriter()).export(workspace, runId, output);

        assertThat(result.exported()).isEqualTo(4);
        Map<String, JsonNode> rows = new LinkedHashMap<>();
        for (String line : Files.readAllLines(output)) {
            JsonNode node = MAPPER.readTree(line);
            rows.put(node.get("rowKey").stringValue(), node);
        }
        assertThat(rows.get("r2").get("qualityFlags").toString()).contains("INCONSISTENT_HEADING");
        assertThat(rows.get("r3").get("qualityFlags").toString()).contains("SEGMENTS_MERGED");
        assertThat(rows.get("r4").get("qualityFlags").toString()).contains("SEGMENTS_MERGED");
        assertThat(rows.values()).allSatisfy(node ->
                assertThat(node.get("quality").stringValue()).isEqualTo("MACHINE_TRANSLATED"));
        RunQualityService.Report report = quality(runId);
        assertThat(report.byCode().get(QualityFlag.INCONSISTENT_HEADING)).isEqualTo(1);
        assertThat(report.byCode().get(QualityFlag.SEGMENTS_MERGED)).isEqualTo(2);
    }
}
