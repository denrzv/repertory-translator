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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Run export carries offline quality flags without exposing source text or ancestor context. */
class RunExportQualityTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String SECRET_ROOT = "SecretRootToken";
    private static final String SECRET_CHILD = "SecretChildToken";

    @TempDir
    Path dir;

    private Path workspace;

    @BeforeEach
    void setUp() {
        workspace = dir.resolve("ws");
    }

    private static String row(String dataset, String key, String id, String parent, String text) {
        return rowWithNativeId(dataset, key, "\"" + id + "\"",
                parent == null ? null : "\"" + parent + "\"", text);
    }

    private static String rowWithNativeId(String dataset, String key, String nativeId, String parent, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": " + nativeId
                + (parent == null ? "" : ", \"parentId\": " + parent)
                + ", \"chapterId\": 5, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"" + text + "\"}";
    }

    private void importRows(String dataset, String... rows) throws Exception {
        Path input = dir.resolve(dataset + ".jsonl");
        Files.writeString(input, String.join("\n", rows) + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", dataset, input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
    }

    private PlanService.Created createPlan(String dataset, boolean memoryOnly) {
        return new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec()).create(new PlanRequest(dataset, null, PlanRequest.Filters.none(false), null,
                        memoryOnly, null, null, null, null, null, null, workspace));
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

    private RunExportService exportService() {
        return new RunExportService(new RunCandidateReview(TestMemory.STORAGE, new JsonExecutionContextCodec()),
                new JsonlRunExportWriter());
    }

    private void execute(String sql) throws SQLException {
        TestImports.execute(workspace, sql);
    }

    private static Map<String, JsonNode> byRowKey(Path output) throws Exception {
        Map<String, JsonNode> rows = new LinkedHashMap<>();
        for (String line : Files.readAllLines(output)) {
            JsonNode node = MAPPER.readTree(line);
            rows.put(node.get("rowKey").stringValue(), node);
        }
        return rows;
    }

    @Test
    void exportsQualityFlagsPerCandidateWithoutSourceOrAncestorText() throws Exception {
        importRows("quality", row("quality", "clean", "1", null, "Pain, " + SECRET_ROOT),
                row("quality", "side", "2", "1", "Pain, left side, " + SECRET_CHILD));
        PlanService.Created plan = createPlan("quality", false);
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(plan.planId(), null,
                ProviderName.MOCK, null, null, workspace));
        orchestrator.execute(workspace, started.runId(), new OptIn(ProviderName.MOCK, plan.planId(),
                plan.plan().digest(), EnumSet.of(Operation.TRANSLATE)));
        long runId = started.runId();
        execute("UPDATE translation_candidate SET target_text = 'боль' WHERE run_id = " + runId
                + " AND row_key = 'clean'");
        execute("UPDATE translation_candidate SET target_text = 'боль справа' WHERE run_id = " + runId
                + " AND row_key = 'side'");
        Path output = Files.createDirectory(dir.resolve("out-flags")).resolve("results.jsonl");

        RunExportService.ExportResult result = exportService().export(workspace, runId, output);

        assertThat(result.exported()).isEqualTo(2);
        Map<String, JsonNode> rows = byRowKey(output);
        JsonNode side = rows.get("side");
        JsonNode clean = rows.get("clean");
        assertThat(side.get("qualityFlags")).hasSize(1);
        assertThat(side.get("qualityFlags").get(0).stringValue()).isEqualTo("SIDE");
        assertThat(clean.get("qualityFlags").isEmpty()).isTrue();
        assertThat(side.get("quality").stringValue()).isEqualTo("MACHINE_TRANSLATED");
        assertThat(clean.get("quality").stringValue()).isEqualTo("MACHINE_TRANSLATED");
        assertThat(side.get("redistribution").stringValue()).isEqualTo("UNKNOWN");
        assertThat(clean.get("redistribution").stringValue()).isEqualTo("UNKNOWN");
        assertThat(side.get("format").stringValue()).isEqualTo(JsonlRunExportWriter.FORMAT);
        assertThat(clean.get("format").stringValue()).isEqualTo(JsonlRunExportWriter.FORMAT);
        assertThat(side.get("nativeId").stringValue()).isEqualTo("2");
        assertThat(clean.get("nativeId").stringValue()).isEqualTo("1");
        String content = Files.readString(output);
        assertThat(content).startsWith("{\"format\":\"repertory-run-export-v1\",");
        assertThat(content).contains("\"rowKey\":\"side\",\"nativeId\":\"2\",\"targetLanguage\":");
        assertThat(content).contains("\"quality\":\"MACHINE_TRANSLATED\",\"qualityFlags\":[\"SIDE\"],"
                + "\"redistribution\":\"UNKNOWN\"");
        assertThat(content).doesNotContain(SECRET_ROOT, SECRET_CHILD, "Pain", "left side");
    }

    @Test
    void exportsTypedNativeIdsInDeclaredRowFormat() throws Exception {
        importRows("typed-ids", rowWithNativeId("typed-ids", "integer", "7", null, "Sleep"),
                rowWithNativeId("typed-ids", "string", "\"A-7\"", null, "Head"));
        PlanService.Created plan = createPlan("typed-ids", false);
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(plan.planId(), null,
                ProviderName.MOCK, null, null, workspace));
        orchestrator.execute(workspace, started.runId(), new OptIn(ProviderName.MOCK, plan.planId(),
                plan.plan().digest(), EnumSet.of(Operation.TRANSLATE)));
        Path output = Files.createDirectory(dir.resolve("out-native-ids")).resolve("results.jsonl");

        RunExportService.ExportResult result = exportService().export(workspace, started.runId(), output);

        assertThat(result.exported()).isEqualTo(2);
        Map<String, JsonNode> rows = byRowKey(output);
        JsonNode integer = rows.get("integer");
        JsonNode string = rows.get("string");
        assertThat(integer.get("format").stringValue()).isEqualTo(JsonlRunExportWriter.FORMAT);
        assertThat(string.get("format").stringValue()).isEqualTo(JsonlRunExportWriter.FORMAT);
        assertThat(integer.get("nativeId").isIntegralNumber()).isTrue();
        assertThat(integer.get("nativeId").longValue()).isEqualTo(7L);
        assertThat(string.get("nativeId").isString()).isTrue();
        assertThat(string.get("nativeId").stringValue()).isEqualTo("A-7");
        List<String> lines = Files.readAllLines(output);
        assertThat(lines).allSatisfy(line -> assertThat(line)
                .startsWith("{\"format\":\"repertory-run-export-v1\",\"candidateId\":"));
        assertThat(lines).anyMatch(line -> line.contains("\"rowKey\":\"integer\",\"nativeId\":7,\"targetLanguage\":"));
        assertThat(lines).anyMatch(line ->
                line.contains("\"rowKey\":\"string\",\"nativeId\":\"A-7\",\"targetLanguage\":"));
    }

    @Test
    void exportsDistinctRowKeysThatShareANativeId() throws Exception {
        importRows("collide", rowWithNativeId("collide", "one", "7", null, "Sleep"),
                rowWithNativeId("collide", "two", "8", null, "Head"));
        PlanService.Created plan = createPlan("collide", false);
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(plan.planId(), null,
                ProviderName.MOCK, null, null, workspace));
        orchestrator.execute(workspace, started.runId(), new OptIn(ProviderName.MOCK, plan.planId(),
                plan.plan().digest(), EnumSet.of(Operation.TRANSLATE)));
        execute("UPDATE source_rubric SET native_id = 7 WHERE row_key = 'two' AND snapshot_id ="
                + " (SELECT snapshot_id FROM dataset_snapshot WHERE dataset_id = 'collide')");
        Path output = Files.createDirectory(dir.resolve("out-collide")).resolve("results.jsonl");

        RunExportService.ExportResult result = exportService().export(workspace, started.runId(), output);

        assertThat(result.exported()).isEqualTo(2);
        Map<String, JsonNode> rows = byRowKey(output);
        assertThat(rows).containsOnlyKeys("one", "two");
        assertThat(rows.get("one").get("nativeId").isIntegralNumber()).isTrue();
        assertThat(rows.get("two").get("nativeId").isIntegralNumber()).isTrue();
        assertThat(rows.get("one").get("nativeId").longValue()).isEqualTo(7L);
        assertThat(rows.get("two").get("nativeId").longValue()).isEqualTo(7L);
        assertThat(rows.get("one").get("rowKey").stringValue()).isEqualTo("one");
        assertThat(rows.get("two").get("rowKey").stringValue()).isEqualTo("two");
    }

    @Test
    void exportsFlaggedMemoryCandidateDeterministicallyAndReadOnly() throws Exception {
        TestMemory.importMemoryFixture("mem-a", workspace, ProviderPlans.PERMITTED,
                "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", workspace);
        TestMemory.importMemoryFixture("mem-b", workspace, ProviderPlans.PERMITTED);
        PlanService.Created created = createPlan("mem-b", true);
        ResumeService service = new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, orchestrator());
        RunOrchestrator.Started started = service.start(new RunOrchestrator.StartRequest(created.planId(), null,
                ProviderName.MOCK, null, null, workspace));
        service.resume(workspace, started.runId(), null);
        long runId = started.runId();
        long candidateId = Long.parseLong(TestImports.rowsUnchecked(workspace,
                "SELECT MIN(candidate_id) FROM translation_candidate WHERE run_id = " + runId).getFirst());
        execute("UPDATE translation_candidate SET target_text = 'сон слева' WHERE candidate_id = " + candidateId);
        byte[] database = Files.readAllBytes(workspace.resolve("workspace.sqlite"));
        Path outDir = Files.createDirectory(dir.resolve("out-memory"));
        Path first = outDir.resolve("first.jsonl");
        Path second = outDir.resolve("second.jsonl");

        RunExportService export = exportService();
        RunExportService.ExportResult firstResult = export.export(workspace, runId, first);
        RunExportService.ExportResult secondResult = export.export(workspace, runId, second);

        assertThat(Files.readAllBytes(second)).isEqualTo(Files.readAllBytes(first));
        assertThat(secondResult.sha256()).isEqualTo(firstResult.sha256());
        assertThat(Files.readAllBytes(workspace.resolve("workspace.sqlite"))).isEqualTo(database);
        JsonNode flagged = findCandidate(first, candidateId);
        assertThat(flagged.get("format").stringValue()).isEqualTo(JsonlRunExportWriter.FORMAT);
        assertThat(flagged.get("nativeId").isString()).isTrue();
        assertThat(flagged.get("origin").stringValue()).isEqualTo("MEMORY");
        assertThat(flagged.get("quality").stringValue()).isEqualTo("IMPORTED_UNVERIFIED");
        assertThat(flagged.get("qualityFlags").isEmpty()).isFalse();
        assertThat(flagged.get("qualityFlags").toString()).contains("\"SIDE\"");
        assertThat(flagged.get("evidenceIds").isEmpty()).isFalse();
        assertThat(findCandidate(second, candidateId)).isEqualTo(flagged);
    }

    private static JsonNode findCandidate(Path output, long candidateId) throws Exception {
        for (String line : Files.readAllLines(output)) {
            JsonNode node = MAPPER.readTree(line);
            if (node.get("candidateId").longValue() == candidateId) {
                return node;
            }
        }
        throw new AssertionError("candidate " + candidateId + " was not exported");
    }
}
