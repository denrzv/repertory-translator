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
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Review, flags and export of assembled flat-segment paths. */
class FlatSegmentExecutionTest {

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

    private PlanService.Created createPlan(String dataset, List<String> rows, String flatStrategy) {
        PlanRequest.Filters filters = rows.isEmpty() ? PlanRequest.Filters.none(false)
                : new PlanRequest.Filters(false, List.of(), List.of(), List.of(), rows, List.of(), List.of(),
                        List.of(), List.of());
        return new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec()).create(new PlanRequest(dataset, null, filters, null, false, null, null, null,
                        null, null, null, workspace, flatStrategy));
    }

    private long runMock(PlanService.Created plan) {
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

    private void setTarget(long runId, String rowKey, String target) throws SQLException {
        TestImports.execute(workspace, "UPDATE translation_candidate SET target_text = '"
                + target.replace("'", "''") + "' WHERE run_id = " + runId + " AND row_key = '" + rowKey + "'");
    }

    private RunCandidateReview.Review review(long runId) {
        return new RunCandidateReview(TestMemory.STORAGE, new JsonExecutionContextCodec()).review(workspace, runId);
    }

    private static RunCandidateReview.ReviewedCandidate candidate(RunCandidateReview.Review review, String rowKey) {
        return review.candidates().stream().filter(entry -> entry.candidate().rowKey().equals(rowKey)).findFirst()
                .orElseThrow();
    }

    private Map<String, JsonNode> export(long runId, String name) throws Exception {
        Path output = Files.createDirectory(dir.resolve(name)).resolve("results.jsonl");
        new RunExportService(new RunCandidateReview(TestMemory.STORAGE, new JsonExecutionContextCodec()),
                new JsonlRunExportWriter()).export(workspace, runId, output);
        Map<String, JsonNode> rows = new LinkedHashMap<>();
        for (String line : Files.readAllLines(output)) {
            JsonNode node = MAPPER.readTree(line);
            rows.put(node.get("rowKey").stringValue(), node);
        }
        return rows;
    }

    @Test
    void assembledSegmentPathsUseParentSuccessesAndOwnTargetText() throws Exception {
        String dataset = "assembled";
        importRows(dataset, List.of(flatRow(dataset, "r1", "Sleep"), flatRow(dataset, "r2", "Sleep, deep"),
                flatRow(dataset, "r3", "Sleep, deep, menses, during")));
        long runId = runMock(createPlan(dataset, List.of(), "segments"));
        setTarget(runId, "r1", "Сон");
        setTarget(runId, "r2", "глубокий");
        setTarget(runId, "r3", "менструация, во время");

        RunCandidateReview.Review review = review(runId);

        assertThat(candidate(review, "r1").targetPath()).isEqualTo("Сон");
        assertThat(candidate(review, "r2").targetPath()).isEqualTo("Сон, глубокий");
        assertThat(candidate(review, "r3").targetPath()).isEqualTo("Сон, глубокий, менструация, во время");
        assertThat(candidate(review, "r3").candidate().targetText()).isEqualTo("менструация, во время");
        assertThat(candidate(review, "r3").unit().strategy()).isEqualTo(Strategy.TREE_LABEL);
        assertThat(candidate(review, "r3").unit().context()).containsExactly("Sleep, deep");
        assertThat(candidate(review, "r3").qualityFlags()).doesNotContain(QualityFlag.PATH_INCOMPLETE);
        assertThat(review.candidates()).allMatch(entry ->
                entry.candidate().quality() == CandidateQuality.MACHINE_TRANSLATED);
        Map<String, JsonNode> rows = export(runId, "out-assembled");
        assertThat(rows.get("r1").get("targetPath").stringValue()).isEqualTo("Сон");
        assertThat(rows.get("r2").get("targetPath").stringValue()).isEqualTo("Сон, глубокий");
        assertThat(rows.get("r3").get("targetPath").stringValue())
                .isEqualTo("Сон, глубокий, менструация, во время");
        assertThat(rows.get("r3").get("targetText").stringValue()).isEqualTo("менструация, во время");
        String line = Files.readString(dir.resolve("out-assembled").resolve("results.jsonl"));
        assertThat(line).contains("\"targetText\":\"менструация, во время\",\"targetPath\":\"Сон, глубокий,"
                + " менструация, во время\"");
    }

    @Test
    void missingAncestorOrNullParentPathLeavesTargetPathNullAndFlagsPathIncomplete() throws Exception {
        String dataset = "incomplete";
        importRows(dataset, List.of(flatRow(dataset, "r1", "Sleep"), flatRow(dataset, "r2", "Sleep, deep"),
                flatRow(dataset, "r3", "Sleep, deep, menses, during")));
        long missingParentRun = runMock(createPlan(dataset, List.of("r1", "r3"), "segments"));
        setTarget(missingParentRun, "r1", "Сон");
        setTarget(missingParentRun, "r3", "во время");

        RunCandidateReview.Review missingParentReview = review(missingParentRun);

        assertThat(candidate(missingParentReview, "r1").targetPath()).isEqualTo("Сон");
        assertThat(candidate(missingParentReview, "r1").qualityFlags()).doesNotContain(QualityFlag.PATH_INCOMPLETE);
        assertThat(candidate(missingParentReview, "r3").targetPath()).isNull();
        assertThat(candidate(missingParentReview, "r3").qualityFlags()).contains(QualityFlag.PATH_INCOMPLETE);
        assertThat(candidate(missingParentReview, "r3").candidate().quality())
                .isEqualTo(CandidateQuality.MACHINE_TRANSLATED);
        Map<String, JsonNode> missingRows = export(missingParentRun, "out-missing");
        assertThat(missingRows.get("r3").get("targetPath").isNull()).isTrue();
        assertThat(missingRows.get("r3").get("targetText").stringValue()).isEqualTo("во время");
        assertThat(missingRows.get("r1").get("targetPath").stringValue()).isEqualTo("Сон");

        long nullParentRun = runMock(createPlan(dataset, List.of("r2", "r3"), "segments"));
        setTarget(nullParentRun, "r2", "глубокий");
        setTarget(nullParentRun, "r3", "во время");
        RunCandidateReview.Review nullParentReview = review(nullParentRun);

        assertThat(candidate(nullParentReview, "r2").targetPath()).isNull();
        assertThat(candidate(nullParentReview, "r2").qualityFlags()).contains(QualityFlag.PATH_INCOMPLETE);
        assertThat(candidate(nullParentReview, "r3").targetPath()).isNull();
        assertThat(candidate(nullParentReview, "r3").qualityFlags()).contains(QualityFlag.PATH_INCOMPLETE);
    }

    @Test
    void rowsWithoutParentUseOwnTextAndOtherStrategiesExportNullTargetPath() throws Exception {
        String segmentsDataset = "segments-root";
        importRows(segmentsDataset, List.of(flatRow(segmentsDataset, "r1", "Sleep")));
        long segmentsRun = runMock(createPlan(segmentsDataset, List.of(), "segments"));
        setTarget(segmentsRun, "r1", "Сон");
        assertThat(candidate(review(segmentsRun), "r1").targetPath()).isEqualTo("Сон");
        assertThat(candidate(review(segmentsRun), "r1").qualityFlags()).doesNotContain(QualityFlag.PATH_INCOMPLETE);
        assertThat(export(segmentsRun, "out-root").get("r1").get("targetPath").stringValue()).isEqualTo("Сон");

        String flatDataset = "flat-default";
        importRows(flatDataset, List.of(flatRow(flatDataset, "r1", "Sleep, deep")));
        long flatRun = runMock(createPlan(flatDataset, List.of(), null));
        setTarget(flatRun, "r1", "Сон, глубокий");
        assertThat(candidate(review(flatRun), "r1").targetPath()).isNull();
        assertThat(candidate(review(flatRun), "r1").qualityFlags()).doesNotContain(QualityFlag.PATH_INCOMPLETE);
        assertThat(export(flatRun, "out-flat").get("r1").get("targetPath").isNull()).isTrue();

        String treeDataset = "tree-target";
        importRows(treeDataset, List.of(treeRow(treeDataset, "root", "1", null, "Sleep"),
                treeRow(treeDataset, "child", "2", "1", "waking")));
        long treeRun = runMock(createPlan(treeDataset, List.of(), null));
        setTarget(treeRun, "root", "Сон");
        setTarget(treeRun, "child", "пробуждение");
        assertThat(review(treeRun).candidates()).allSatisfy(entry -> {
            assertThat(entry.targetPath()).isNull();
            assertThat(entry.qualityFlags()).doesNotContain(QualityFlag.PATH_INCOMPLETE);
        });
        assertThat(export(treeRun, "out-tree").values()).allSatisfy(row ->
                assertThat(row.get("targetPath").isNull()).isTrue());
    }

    @Test
    void explicitTreeRowsUnderSegmentsNeverGetSegmentsMergedOrTargetPath() throws Exception {
        String dataset = "segment-explicit-tree";
        importRows(dataset, List.of(treeRow(dataset, "root", "1", null, "Sleep, waking"),
                treeRow(dataset, "child", "2", "1", "waking, night")));
        long runId = runMock(createPlan(dataset, List.of(), "segments"));
        setTarget(runId, "root", "Сон");
        setTarget(runId, "child", "пробуждение");

        RunCandidateReview.Review review = review(runId);

        assertThat(review.candidates()).hasSize(2).allSatisfy(entry -> {
            assertThat(entry.unit().strategy()).isEqualTo(Strategy.TREE_LABEL);
            assertThat(entry.targetPath()).isNull();
            assertThat(entry.qualityFlags()).doesNotContain(QualityFlag.SEGMENTS_MERGED,
                    QualityFlag.PATH_INCOMPLETE);
        });
        assertThat(export(runId, "out-segment-tree").values()).allSatisfy(row ->
                assertThat(row.get("targetPath").isNull()).isTrue());
    }

    @Test
    void mockRunExportsParentRenderingOnceWhenWholePathMemoryIsReusable() throws Exception {
        TestMemory.importMemoryFixture("mem-segments", workspace, ProviderPlans.PERMITTED);
        TestMemory.build("mem-segments", workspace);
        long runId = runMock(createPlan("mem-segments", List.of(), "segments"));

        RunCandidateReview.Review review = review(runId);
        String childTarget = MockProvider.translate("ru", "deep");
        String expectedPath = "Сон, " + childTarget;

        assertThat(candidate(review, "g-root").candidate().targetText()).isEqualTo("Сон");
        assertThat(candidate(review, "g-root").targetPath()).isEqualTo("Сон");
        assertThat(candidate(review, "g-child").candidate().targetText()).isEqualTo(childTarget);
        assertThat(candidate(review, "g-child").targetPath()).isEqualTo(expectedPath);
        assertThat(expectedPath.indexOf("Сон")).isEqualTo(expectedPath.lastIndexOf("Сон"));
        Map<String, JsonNode> rows = export(runId, "out-memory-segments");
        assertThat(rows.get("g-child").get("targetText").stringValue()).isEqualTo(childTarget);
        assertThat(rows.get("g-child").get("targetPath").stringValue()).isEqualTo(expectedPath);
        assertThat(rows.get("g-root").get("targetPath").stringValue()).isEqualTo("Сон");
    }

    @Test
    void segmentsMergedAppliesToSegmentLabelsAndHeadingsStayFlatPathOnly() throws Exception {
        String dataset = "segment-flags";
        importRows(dataset, List.of(flatRow(dataset, "r1", "Sleep"), flatRow(dataset, "r2", "Sleep, deep"),
                flatRow(dataset, "r3", "Sleep, deep, menses, during")));
        long runId = runMock(createPlan(dataset, List.of(), "segments"));
        setTarget(runId, "r1", "Сон");
        setTarget(runId, "r2", "глубокий");
        setTarget(runId, "r3", "во время менструации");

        RunCandidateReview.Review review = review(runId);

        assertThat(candidate(review, "r3").qualityFlags()).contains(QualityFlag.SEGMENTS_MERGED)
                .doesNotContain(QualityFlag.INCONSISTENT_HEADING, QualityFlag.PATH_INCOMPLETE);
        assertThat(candidate(review, "r3").targetPath()).isEqualTo("Сон, глубокий, во время менструации");
        assertThat(review.candidates()).allSatisfy(entry ->
                assertThat(entry.qualityFlags()).doesNotContain(QualityFlag.INCONSISTENT_HEADING));

        long incompleteRun = runMock(createPlan(dataset, List.of("r3"), "segments"));
        setTarget(incompleteRun, "r3", "во время менструации");
        RunCandidateReview.ReviewedCandidate incomplete = candidate(review(incompleteRun), "r3");

        assertThat(incomplete.targetPath()).isNull();
        assertThat(incomplete.qualityFlags()).containsExactly(QualityFlag.PATH_INCOMPLETE,
                QualityFlag.SEGMENTS_MERGED);
        assertThat(incomplete.candidate().quality()).isEqualTo(CandidateQuality.MACHINE_TRANSLATED);
    }
}
