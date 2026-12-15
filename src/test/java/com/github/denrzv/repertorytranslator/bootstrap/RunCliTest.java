package com.github.denrzv.repertorytranslator.bootstrap;

import static com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonlRunExportWriter;
import com.github.denrzv.repertorytranslator.application.execution.RunOrchestrator;
import com.github.denrzv.repertorytranslator.application.execution.RunQualityService;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.Run;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import com.github.denrzv.repertorytranslator.domain.quality.QualityFlag;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Group 8: minimal {@code run} CLI commands, export, status, reconcile and paid-start validation. */
class RunCliTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Path EXAMPLE_SETTINGS = Path.of("examples/provider-settings.example.json");
    private static final Path PROFILE = Path.of("src/test/resources/ledger/profile-deepl-100-eur.json");

    @TempDir
    Path dir;

    private Path ws;

    @BeforeEach
    void setUp() {
        ws = dir.resolve("ws");
    }

    private Run run(Object... args) {
        return CliCommandsTest.run(args);
    }

    private JsonNode json(Run run) {
        assertThat(run.exit()).as(run.err()).isZero();
        return MAPPER.readTree(run.out());
    }

    private void importSynthetic() {
        assertThat(run("import", "--adapter", "jsonl", "--dataset", "synthetic-en", "--input",
                "examples/rubrics.jsonl", "--workspace", ws, "--rights",
                "external-processing=permitted").exit()).isZero();
    }

    private long createPlan(String dataset) {
        assertThat(run("plan", "create", "--dataset", dataset, "--workspace", ws).exit()).isZero();
        return Long.parseLong(TestImports.rowsUnchecked(ws,
                "SELECT plan_id FROM translation_plan ORDER BY plan_id DESC LIMIT 1").getFirst());
    }

    @Test
    void runGroupHelpListsOnlyLiteCommandsAndCreatesNothing() throws IOException {
        assertThat(run("--help").out()).contains("run");
        Run help = run("run", "--help");
        assertThat(help.exit()).isZero();
        assertThat(help.out()).contains("start", "resume", "status", "reconcile", "export", "quality")
                .doesNotContain("rollback", "list");
        assertThat(run("run").exit()).isEqualTo(2);
        assertThat(run("run", "status", "--help").exit()).isZero();
        assertThat(run("run", "export", "--help").exit()).isZero();
        assertThat(run("run", "quality", "--help").out().replaceAll("\\s+", " "))
                .contains("--run", "--limit", "0-20", "0 disables the sample");
        try (var files = Files.list(dir)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void mockEndToEndStartResumeStatusAndExportAreOfflineDeterministicAndReadOnly() throws IOException {
        importSynthetic();
        long plan = createPlan("synthetic-en");

        Run started = run("run", "start", "--plan", plan, "--provider", "mock", "--workspace", ws, "--json");
        assertThat(started.exit()).as(started.err()).isZero();
        JsonNode report = json(started);
        long runId = report.get("runId").longValue();
        assertThat(started.err()).contains("repertory: run " + runId + " executing")
                .doesNotContain("Head", "Pain", "Stitching", "MOCK[");
        assertThat(report.get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(report.get("dispatched").intValue()).isEqualTo(1);
        assertThat(report.get("succeeded").intValue()).isEqualTo(1);
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_candidate"))
                .containsExactly("3");

        byte[] database = Files.readAllBytes(ws.resolve("workspace.sqlite"));
        Run status = run("run", "status", "--run", runId, "--workspace", ws, "--json");
        assertThat(status.exit()).as(status.err()).isZero();
        assertThat(status.err()).isEmpty();
        JsonNode statusJson = json(status);
        assertThat(statusJson.get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(statusJson.get("scheduledPlanItems").longValue()).isEqualTo(3);
        assertThat(statusJson.get("workItems").get("total").intValue()).isEqualTo(1);
        assertThat(statusJson.get("workItems").get("byState").get("SUCCEEDED").intValue()).isEqualTo(1);
        assertThat(statusJson.get("reservation").isNull()).isTrue();
        assertThat(statusJson.get("unresolvedCharges")).isEmpty();
        assertThat(status.out()).doesNotContain("Head", "Pain", "Stitching", "MOCK[");
        assertThat(run("run", "status", "--run", runId, "--workspace", ws, "--json", "--jsonl").exit())
                .isEqualTo(2);
        Run statusText = run("run", "status", "--run", runId, "--workspace", ws);
        assertThat(statusText.exit()).as(statusText.err()).isZero();
        assertThat(statusText.out()).contains("Run " + runId + ": COMPLETED (mock)", "Failures: none");
        assertThat(Files.readAllBytes(ws.resolve("workspace.sqlite"))).isEqualTo(database);

        Run resumed = run("run", "resume", "--run", runId, "--workspace", ws, "--json");
        assertThat(resumed.exit()).as(resumed.err()).isZero();
        assertThat(resumed.err()).isEmpty();
        assertThat(json(resumed).get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(json(resumed).get("dispatched").intValue()).isZero();
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_candidate"))
                .containsExactly("3");

        Path out = Files.createDirectory(dir.resolve("out")).resolve("results.jsonl");
        Run exported = run("run", "export", "--run", runId, "--output", out, "--workspace", ws, "--json");
        assertThat(exported.exit()).as(exported.err()).isZero();
        JsonNode exportJson = json(exported);
        assertThat(exportJson.get("exported").intValue()).isEqualTo(3);
        assertThat(exportJson.get("notRedistributable").intValue()).isEqualTo(3);
        assertThat(exportJson.get("partial").booleanValue()).isFalse();
        assertThat(exportJson.get("notice").stringValue()).contains("must not be redistributed");
        List<String> lines = Files.readAllLines(out);
        assertThat(lines).hasSize(3).allSatisfy(line -> assertThat(line)
                .startsWith("{\"format\":\"repertory-run-export-v1\",")
                .contains("\"nativeId\":\"r", "\"origin\":\"MOCK\"", "\"targetText\":", "\"runId\":",
                        "\"qualityFlags\":[\"SCRIPT\"]", "\"redistribution\":\"UNKNOWN\""));
        Path again = out.resolveSibling("again.jsonl");
        assertThat(run("run", "export", "--run", runId, "--output", again, "--workspace", ws).exit()).isZero();
        assertThat(Files.readAllBytes(again)).isEqualTo(Files.readAllBytes(out));
        assertThat(run("run", "export", "--run", runId, "--output", out, "--workspace", ws).exit()).isEqualTo(2);
        assertThat(run("run", "export", "--run", runId, "--output", ws.resolve("bad.jsonl"), "--workspace", ws)
                .exit()).isEqualTo(2);
        assertThat(Files.readAllBytes(ws.resolve("workspace.sqlite"))).isEqualTo(database);
    }

    @Test
    void exportReadbackMatchesSummaryAndRepeatsIdentically() throws Exception {
        TestMemory.importMemoryFixture("mem-a", ws, ProviderPlans.PERMITTED,
                "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", ws);
        TestMemory.importMemoryFixture("mem-b", ws, ProviderPlans.PERMITTED);
        assertThat(run("plan", "create", "--dataset", "mem-b", "--memory-only", "--workspace", ws).exit()).isZero();
        long plan = Long.parseLong(TestImports.rowsUnchecked(ws,
                "SELECT plan_id FROM translation_plan ORDER BY plan_id DESC LIMIT 1").getFirst());
        Run started = run("run", "start", "--plan", plan, "--provider", "mock", "--workspace", ws, "--json");
        assertThat(started.exit()).as(started.err()).isZero();
        JsonNode startReport = json(started);
        long runId = startReport.get("runId").longValue();
        assertThat(startReport.get("state").stringValue()).isEqualTo("COMPLETED");
        byte[] database = Files.readAllBytes(ws.resolve("workspace.sqlite"));
        Path outDir = Files.createDirectory(dir.resolve("readback"));
        Path first = outDir.resolve("first.jsonl");
        Path second = outDir.resolve("second.jsonl");

        Run firstExport = run("run", "export", "--run", runId, "--output", first, "--workspace", ws, "--json");

        assertThat(firstExport.exit()).as(firstExport.err()).isZero();
        JsonNode summary = json(firstExport);
        assertThat(summary.get("partial").booleanValue()).isTrue();
        assertThat(summary.get("exported").intValue()).isPositive();
        assertThat(summary.get("coverage").get("byKind").get("UNMATCHED").intValue()).isPositive();
        byte[] bytes = Files.readAllBytes(first);
        assertThat(sha256Hex(bytes)).isEqualTo(summary.get("sha256").stringValue());
        List<String> lines = Files.readAllLines(first);
        assertThat(lines).hasSize(summary.get("exported").intValue());
        Set<String> expectedKeys = new HashSet<>(TestImports.rowsUnchecked(ws,
                "SELECT s.snapshot_ref || '|' || c.row_key || '|' || u.target_language"
                        + " FROM translation_candidate c"
                        + " JOIN dataset_snapshot s ON s.snapshot_id = c.snapshot_id AND s.status = 'PUBLISHED'"
                        + " JOIN translation_unit u ON u.unit_id = c.unit_id"
                        + " WHERE c.run_id = " + runId + " AND c.quality <> 'FAILED'"));
        List<String> snapshotRefs = TestImports.rowsUnchecked(ws,
                "SELECT DISTINCT snapshot_ref FROM dataset_snapshot WHERE snapshot_id IN"
                        + " (SELECT snapshot_id FROM translation_candidate WHERE run_id = " + runId
                        + " AND quality <> 'FAILED')");
        assertThat(snapshotRefs).hasSize(1);
        String snapshotRef = snapshotRefs.getFirst();
        Set<String> keys = new HashSet<>();
        for (String line : lines) {
            JsonNode row = MAPPER.readTree(line);
            assertThat(row.isObject()).isTrue();
            assertThat(row.get("snapshotRef").stringValue()).isEqualTo(snapshotRef);
            String key = row.get("snapshotRef").stringValue() + "|" + row.get("rowKey").stringValue()
                    + "|" + row.get("targetLanguage").stringValue();
            assertThat(keys.add(key)).as("unique key %s", key).isTrue();
        }
        assertThat(keys).isEqualTo(expectedKeys);
        Run secondExport = run("run", "export", "--run", runId, "--output", second, "--workspace", ws, "--json");
        assertThat(secondExport.exit()).as(secondExport.err()).isZero();
        JsonNode secondSummary = json(secondExport);
        assertThat(secondSummary.get("sha256").stringValue()).isEqualTo(summary.get("sha256").stringValue());
        assertThat(Files.readAllBytes(second)).isEqualTo(bytes);
        assertThat(Files.readAllBytes(ws.resolve("workspace.sqlite"))).isEqualTo(database);
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test
    void qualityReportsMixedRunCoverageTotalsFlagsAndSampleLimitsReadOnly() throws Exception {
        TestMemory.importMemoryFixture("mem-a", ws, ProviderPlans.PERMITTED,
                "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", ws);
        TestMemory.importMemoryFixture("mem-b", ws, ProviderPlans.PERMITTED);
        assertThat(run("plan", "create", "--dataset", "mem-b", "--memory-only", "--workspace", ws).exit()).isZero();
        long plan = Long.parseLong(TestImports.rowsUnchecked(ws,
                "SELECT plan_id FROM translation_plan ORDER BY plan_id DESC LIMIT 1").getFirst());
        Run started = run("run", "start", "--plan", plan, "--provider", "mock", "--workspace", ws, "--json");
        assertThat(started.exit()).as(started.err()).isZero();
        long runId = json(started).get("runId").longValue();
        List<String> failed = TestImports.rowsUnchecked(ws, "SELECT position FROM work_item WHERE run_id = "
                + runId + " AND state = 'FAILED' ORDER BY position");
        assertThat(failed).hasSizeGreaterThanOrEqualTo(2);
        int pending = Integer.parseInt(failed.getLast());
        TestImports.execute(ws, "UPDATE work_item SET state = 'PENDING', terminal_reason = NULL WHERE run_id = "
                + runId + " AND position = " + pending);
        long flaggedCandidate = Long.parseLong(TestImports.rowsUnchecked(ws,
                "SELECT MIN(candidate_id) FROM translation_candidate WHERE run_id = " + runId).getFirst());
        TestImports.execute(ws, "UPDATE translation_candidate SET target_text = 'сон слева' WHERE candidate_id = "
                + flaggedCandidate);
        byte[] database = Files.readAllBytes(ws.resolve("workspace.sqlite"));

        Run quality = run("run", "quality", "--run", runId, "--workspace", ws, "--json");
        assertThat(quality.exit()).as(quality.err()).isZero();
        JsonNode report = json(quality);
        JsonNode coverage = report.get("coverage");
        assertThat(report.get("runId").longValue()).isEqualTo(runId);
        assertThat(report.get("partial").booleanValue()).isTrue();
        assertThat(coverage.get("scheduledPlanItems").longValue()).isPositive();
        assertThat(coverage.get("workItems").intValue()).isPositive();
        assertThat(coverage.get("byKind").get("APPLY").intValue()).isPositive();
        assertThat(coverage.get("byKind").get("UNMATCHED").intValue()).isPositive();
        assertThat(coverage.get("byState").get("SUCCEEDED").intValue()).isPositive();
        assertThat(coverage.get("byState").get("FAILED").intValue()).isPositive();
        assertThat(coverage.get("byState").get("PENDING").intValue()).isEqualTo(1);
        assertThat(coverage.get("failures")).isNotEmpty();
        assertThat(report.get("sampleLimit").intValue()).isEqualTo(RunQualityService.DEFAULT_LIMIT);
        assertThat(report.get("notice").stringValue()).isEqualTo(RunQualityService.NOTICE);
        assertThat(report.get("byCode").size()).isEqualTo(QualityFlag.values().length);
        assertThat(report.get("checked").intValue()).isPositive();
        assertThat(report.get("flagged").intValue()).isPositive();

        Run text = run("run", "quality", "--run", runId, "--workspace", ws);
        assertThat(text.exit()).as(text.err()).isZero();
        assertThat(text.out()).contains("Run " + runId, "Coverage:", "Work items by state", "PENDING=1",
                "Checked: " + report.get("checked").intValue(), "sample limit: 20", "Sample:", "SIDE=",
                RunQualityService.NOTICE).doesNotContain("Sleep", "Head", "night", "restless", "сон");

        Run zeroRun = run("run", "quality", "--run", runId, "--limit", "0", "--workspace", ws, "--json");
        assertThat(zeroRun.exit()).as(zeroRun.err()).isZero();
        JsonNode zero = json(zeroRun);
        assertThat(zeroRun.out().strip().lines().count()).isEqualTo(1);
        assertThat(zero.get("sample")).isEmpty();
        assertThat(zero.get("sampleLimit").intValue()).isZero();
        assertThat(zero.get("checked").intValue()).isEqualTo(report.get("checked").intValue());
        assertThat(zero.get("flagged").intValue()).isEqualTo(report.get("flagged").intValue());
        assertThat(zero.get("byCode")).isEqualTo(report.get("byCode"));

        Path output = Files.createDirectory(dir.resolve("quality-out")).resolve("results.jsonl");
        assertThat(run("run", "export", "--run", runId, "--output", output, "--workspace", ws).exit()).isZero();
        List<String> lines = Files.readAllLines(output);
        Map<String, Integer> tallies = new HashMap<>();
        List<Long> flaggedOrder = new ArrayList<>();
        for (String line : lines) {
            JsonNode node = MAPPER.readTree(line);
            assertThat(node.get("format").stringValue()).isEqualTo(JsonlRunExportWriter.FORMAT);
            assertThat(node.get("nativeId").isNumber() || node.get("nativeId").isString()).isTrue();
            JsonNode flags = node.get("qualityFlags");
            if (!flags.isEmpty()) {
                flaggedOrder.add(node.get("candidateId").longValue());
                for (JsonNode flag : flags) {
                    tallies.merge(flag.stringValue(), 1, Integer::sum);
                }
            }
        }
        assertThat(report.get("checked").intValue()).isEqualTo(lines.size());
        assertThat(report.get("flagged").intValue()).isEqualTo(flaggedOrder.size());
        for (QualityFlag flag : QualityFlag.values()) {
            assertThat(report.get("byCode").get(flag.name()).intValue())
                    .isEqualTo(tallies.getOrDefault(flag.name(), 0));
        }
        List<Long> sampleIds = new ArrayList<>();
        for (JsonNode entry : report.get("sample")) {
            sampleIds.add(entry.get("candidateId").longValue());
        }
        int expectedSample = Math.min(RunQualityService.DEFAULT_LIMIT, flaggedOrder.size());
        assertThat(sampleIds).containsExactlyElementsOf(flaggedOrder.subList(0, expectedSample));

        Run over = run("run", "quality", "--run", runId, "--limit", "21", "--workspace", ws, "--json");
        assertThat(over.exit()).isEqualTo(2);
        assertThat(over.out()).isEmpty();
        Run negative = run("run", "quality", "--run", runId, "--limit", "-1", "--workspace", ws, "--json");
        assertThat(negative.exit()).isEqualTo(2);
        assertThat(negative.out()).isEmpty();
        Run unknown = run("run", "quality", "--run", 999_999, "--workspace", ws, "--json");
        assertThat(unknown.exit()).isEqualTo(2);
        assertThat(unknown.out()).isEmpty();
        assertThat(unknown.err()).contains("unknown run 999999");
        assertThat(Files.readAllBytes(ws.resolve("workspace.sqlite"))).isEqualTo(database);
    }

    @Test
    void qualityAndExportReportFlatPathCodesWithoutChangingCandidateQuality() throws Exception {
        Path input = dir.resolve("flat-quality.jsonl");
        String dataset = "flat-quality";
        Files.writeString(input, String.join("\n",
                flatRow(dataset, "r1", "Sleep, deep"),
                flatRow(dataset, "r2", "Sleep, chill"),
                flatRow(dataset, "r3", "Sleep, dreams, stone lying on him"),
                flatRow(dataset, "r4", "Vertigo, turning")) + "\n");
        assertThat(run("import", "--adapter", "jsonl", "--dataset", dataset, "--input", input, "--workspace", ws,
                "--rights", "external-processing=permitted").exit()).isZero();
        long plan = createPlan(dataset);
        Run started = run("run", "start", "--plan", plan, "--provider", "mock", "--workspace", ws, "--json");
        assertThat(started.exit()).as(started.err()).isZero();
        long runId = json(started).get("runId").longValue();
        updateTarget(runId, "r1", "Сон, глубокий");
        updateTarget(runId, "r2", "Спи, озноб");
        updateTarget(runId, "r3", "Сон, сны");
        updateTarget(runId, "r4", "Головокружение");
        byte[] database = Files.readAllBytes(ws.resolve("workspace.sqlite"));

        JsonNode quality = json(run("run", "quality", "--run", runId, "--workspace", ws, "--json"));
        assertThat(quality.get("byCode").get("INCONSISTENT_HEADING").intValue()).isEqualTo(1);
        assertThat(quality.get("byCode").get("SEGMENTS_MERGED").intValue()).isEqualTo(2);
        assertThat(quality.get("flagged").intValue()).isEqualTo(3);

        Path output = Files.createDirectory(dir.resolve("flat-out")).resolve("results.jsonl");
        Run exported = run("run", "export", "--run", runId, "--output", output, "--workspace", ws, "--json");
        assertThat(exported.exit()).as(exported.err()).isZero();
        Map<String, JsonNode> rows = new HashMap<>();
        for (String line : Files.readAllLines(output)) {
            JsonNode node = MAPPER.readTree(line);
            rows.put(node.get("rowKey").stringValue(), node);
        }
        assertThat(rows.get("r1").get("qualityFlags").isEmpty()).isTrue();
        assertThat(rows.get("r2").get("qualityFlags").toString()).isEqualTo("[\"INCONSISTENT_HEADING\"]");
        assertThat(rows.get("r3").get("qualityFlags").toString()).isEqualTo("[\"SEGMENTS_MERGED\"]");
        assertThat(rows.get("r4").get("qualityFlags").toString()).isEqualTo("[\"SEGMENTS_MERGED\"]");
        assertThat(rows.values()).allSatisfy(node ->
                assertThat(node.get("quality").stringValue()).isEqualTo("MACHINE_TRANSLATED"));
        assertThat(Files.readAllBytes(ws.resolve("workspace.sqlite"))).isEqualTo(database);
    }

    private static String flatRow(String dataset, String key, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + key
                + "\", \"structure\": \"FLAT_PATH\", \"sourceLanguage\": \"en\", \"sourceText\": \"" + text + "\"}";
    }

    private void updateTarget(long runId, String rowKey, String target) throws Exception {
        TestImports.execute(ws, "UPDATE translation_candidate SET target_text = '" + target
                + "' WHERE run_id = " + runId + " AND row_key = '" + rowKey + "'");
    }

    @Test
    void exportRejectsStructuralCandidateViolationsWithExitThreeAndWritesNothing() throws Exception {
        importSynthetic();
        long plan = createPlan("synthetic-en");
        Run started = run("run", "start", "--plan", plan, "--provider", "mock", "--workspace", ws, "--json");
        assertThat(started.exit()).as(started.err()).isZero();
        long runId = json(started).get("runId").longValue();
        Path otherSource = Files.writeString(dir.resolve("other-en.jsonl"),
                Files.readString(Path.of("examples/rubrics.jsonl")).replace("\"synthetic-en\"", "\"other-en\""));
        Run otherImport = run("import", "--adapter", "jsonl", "--dataset", "other-en", "--input", otherSource,
                "--workspace", ws, "--rights", "external-processing=permitted");
        assertThat(otherImport.exit()).as(otherImport.err()).isZero();
        Path outDir = Files.createDirectory(dir.resolve("export-out"));
        Path output = outDir.resolve("bad.jsonl");
        byte[] valid = Files.readAllBytes(ws.resolve("workspace.sqlite"));
        List<String> ids = TestImports.rowsUnchecked(ws,
                "SELECT candidate_id FROM translation_candidate ORDER BY candidate_id");
        long first = Long.parseLong(ids.get(0));
        long second = Long.parseLong(ids.get(1));
        String firstRowKey = TestImports.rowsUnchecked(ws,
                "SELECT row_key FROM translation_candidate WHERE candidate_id = " + first).getFirst();
        String otherInput = TestImports.rowsUnchecked(ws,
                "SELECT effective_input_id FROM translation_candidate WHERE candidate_id = " + second).getFirst();
        String otherUnit = TestImports.rowsUnchecked(ws,
                "SELECT unit_id FROM translation_candidate WHERE candidate_id = " + second).getFirst();
        String otherSnapshot = TestImports.rowsUnchecked(ws,
                "SELECT snapshot_id FROM dataset_snapshot WHERE dataset_id = 'other-en'").getFirst();
        String liveWhere = " WHERE plan_id = " + plan + " AND row_key = '" + firstRowKey + "'";
        String clone = "INSERT INTO translation_candidate (plan_id, plan_digest, run_id, position, origin,"
                + " attempt_sequence, operation, request_id, provider, contract_version, settings_fingerprint,"
                + " model_type, effective_input_id, unit_id, snapshot_id, row_key, target_text, quality,"
                + " evidence_json, created_at) SELECT plan_id, plan_digest, run_id, position, origin,"
                + " attempt_sequence, operation, request_id, provider, contract_version, settings_fingerprint,"
                + " model_type, effective_input_id, unit_id, snapshot_id, row_key, target_text, quality,"
                + " evidence_json, created_at FROM translation_candidate WHERE candidate_id = " + first;
        String malformed = "{\"format\":\"execution-context-v1\"}";
        List<String> corruptions = List.of(
                "UPDATE translation_candidate SET effective_input_id = '" + otherInput + "' WHERE candidate_id = "
                        + first,
                "UPDATE translation_candidate SET unit_id = '" + otherUnit + "' WHERE candidate_id = " + first,
                "UPDATE translation_candidate SET target_text = '   ' WHERE candidate_id = " + first,
                clone,
                "UPDATE translation_candidate SET quality = 'FAILED' WHERE candidate_id = " + first,
                "UPDATE work_item SET state = 'FAILED', terminal_reason = 'TEST' WHERE run_id = " + runId,
                "UPDATE translation_candidate SET request_id = 'rq-wrong' WHERE candidate_id = " + first,
                "UPDATE translation_candidate SET plan_digest = '" + "b".repeat(64) + "' WHERE candidate_id = "
                        + first,
                "DELETE FROM source_rubric WHERE row_key = '" + firstRowKey + "' AND snapshot_id ="
                        + " (SELECT snapshot_id FROM translation_candidate WHERE candidate_id = " + first + ")",
                "DELETE FROM plan_item" + liveWhere,
                "UPDATE plan_item SET snapshot_id = " + otherSnapshot + liveWhere,
                "UPDATE plan_item SET unit_id = '" + otherUnit + "'" + liveWhere,
                "UPDATE plan_item SET effective_input_id = '" + otherInput + "'" + liveWhere,
                "UPDATE plan_item SET position = 99" + liveWhere,
                "UPDATE translation_run SET context_digest = '" + "b".repeat(64) + "' WHERE run_id = " + runId,
                "UPDATE translation_run SET context_json = '" + malformed + "', context_digest = '"
                        + ExecutionContext.sha256(malformed) + "' WHERE run_id = " + runId);
        for (String corruption : corruptions) {
            Files.write(ws.resolve("workspace.sqlite"), valid);
            TestImports.execute(ws, corruption);

            Run exported = run("run", "export", "--run", runId, "--output", output, "--workspace", ws);

            assertThat(exported.exit()).as(exported.err()).isEqualTo(3);
            assertThat(exported.out()).isEmpty();
            assertThat(exported.err()).contains("repertory: ")
                    .doesNotContain("Head", "Pain", "Stitching", "MOCK[");
            assertThat(output).doesNotExist();
            try (var files = Files.list(outDir)) {
                assertThat(files).isEmpty();
            }
        }
    }

    @Test
    void paidStartRequiresBudgetOptInAndAllowedProviderBeforeCreatingARun() {
        ProviderPlans.importTree(ws, ProviderPlans.PERMITTED);
        long plan = ProviderPlans.create(ProviderPlans.DATASET, ws, PROFILE).planId();

        Run noBudget = run("run", "start", "--plan", plan, "--provider", "deepl", "--settings", EXAMPLE_SETTINGS,
                "--opt-in", "translate", "--workspace", ws);
        assertThat(noBudget.exit()).isEqualTo(2);
        assertThat(noBudget.err()).contains("budget");
        Run noOptIn = run("run", "start", "--plan", plan, "--provider", "deepl", "--settings", EXAMPLE_SETTINGS,
                "--budget", "EUR:1.00", "--workspace", ws);
        assertThat(noOptIn.exit()).isEqualTo(2);
        assertThat(noOptIn.err()).contains("opt-in");
        Run glossary = run("run", "start", "--plan", plan, "--provider", "deepl", "--settings", EXAMPLE_SETTINGS,
                "--budget", "EUR:1.00", "--opt-in", "translate,glossary_create", "--workspace", ws);
        assertThat(glossary.exit()).isEqualTo(2);
        assertThat(glossary.err()).contains("glossary operations are disabled");
        Run openAi = run("run", "start", "--plan", plan, "--provider", "openai", "--workspace", ws);
        assertThat(openAi.exit()).isEqualTo(2);
        assertThat(openAi.err()).contains("openai is dormant");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_run")).containsExactly("0");
    }

    @Test
    void unpermittedPlanIsRefusedWithExitThreeAndCreatesNoRun() {
        ProviderPlans.importTree(ws);
        long plan = ProviderPlans.create(ProviderPlans.DATASET, ws, PROFILE).planId();

        Run refused = run("run", "start", "--plan", plan, "--provider", "deepl", "--settings", EXAMPLE_SETTINGS,
                "--workspace", ws);

        assertThat(refused.exit()).isEqualTo(3);
        assertThat(refused.err()).contains("EXTERNAL_PROCESSING_NOT_PERMITTED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_run")).containsExactly("0");
    }

    @Test
    void memoryOnlyStartNeedsNoBudgetOptInOrReservation() throws IOException {
        TestMemory.importMemoryFixture("mem-a", ws, ProviderPlans.PERMITTED,
                "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", ws);
        TestMemory.importMemoryFixture("mem-b", ws, ProviderPlans.PERMITTED);
        assertThat(run("plan", "create", "--dataset", "mem-b", "--memory-only", "--workspace", ws).exit()).isZero();
        long plan = Long.parseLong(TestImports.rowsUnchecked(ws,
                "SELECT plan_id FROM translation_plan ORDER BY plan_id DESC LIMIT 1").getFirst());

        Run started = run("run", "start", "--plan", plan, "--provider", "mock", "--workspace", ws, "--json");

        assertThat(started.exit()).as(started.err()).isZero();
        JsonNode json = json(started);
        assertThat(json.get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM budget_reservation")).containsExactly("0");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_candidate"))
                .allSatisfy(count -> assertThat(Integer.parseInt(count)).isPositive());
        Path out = Files.createDirectory(dir.resolve("out")).resolve("local.jsonl");
        Run exported = run("run", "export", "--run", json.get("runId").longValue(), "--output", out,
                "--workspace", ws, "--json");
        assertThat(exported.exit()).as(exported.err()).isZero();
        JsonNode export = json(exported);
        assertThat(export.get("exported").intValue()).isPositive();
        assertThat(export.get("partial").booleanValue()).isTrue();
        assertThat(export.get("notRedistributable").intValue()).isEqualTo(export.get("exported").intValue());
        assertThat(export.get("coverage").get("byKind").get("UNMATCHED").intValue()).isPositive();
        assertThat(export.get("coverage").get("failures").toString()).contains("UNMATCHED");
    }

    @Test
    void reconcileFinishesAnUnresolvedAttemptAtomicallyWithoutCreatingCandidates() throws IOException {
        Path input = dir.resolve("one.jsonl");
        Files.writeString(input, "{\"datasetId\": \"one\", \"rowKey\": \"r1\", \"rubricId\": \"1\","
                + " \"chapterId\": 2, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"Sleep\"}\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "one", input, ws, null, null,
                List.of(ProviderPlans.PERMITTED)));
        long plan = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec()).create(new PlanRequest("one", null, PlanRequest.Filters.none(false), null,
                        false, null, null, null, null, PROFILE, null, ws)).planId();
        ProviderSettingsFile settings = new JsonProviderSettingsReader().read(EXAMPLE_SETTINGS);
        AtomicBoolean failSend = new AtomicBoolean(true);
        ProviderAdapters real = new ProviderAdapters(TestImports.CLOCK);
        RecordingCredentials credentials = new RecordingCredentials();
        ProviderFactory factory = (name, providerSettings) -> {
            TranslationProvider provider = switch (name) {
                case DEEPL -> new FailingProvider(real.create(name, providerSettings), failSend);
                case MOCK -> real.create(name, providerSettings);
                case OPENAI -> throw new AssertionError("unused provider");
            };
            return provider;
        };
        RunOrchestrator orchestrator = new RunOrchestrator(TestMemory.STORAGE, TestMemory.STORAGE,
                TestMemory.STORAGE, factory, new JsonProfileReader(), new JsonProviderSettingsReader(),
                new JsonExecutionContextCodec(), credentials, TestImports.CLOCK);
        String digest = TestImports.rowsUnchecked(ws,
                "SELECT plan_digest FROM translation_plan WHERE plan_id = " + plan).getFirst();
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(plan, null,
                ProviderName.DEEPL, settings, 1, 1, "EUR:1.00", ws));
        OptIn optIn = new OptIn(ProviderName.DEEPL, plan, digest, EnumSet.of(Operation.TRANSLATE));
        try {
            orchestrator.execute(ws, started.runId(), optIn);
            throw new AssertionError("send should have failed");
        } catch (IllegalStateException expected) {
            assertThat(expected).hasMessageContaining("send crashed");
        }
        assertThat(run("run", "resume", "--run", started.runId(), "--opt-in", "translate", "--workspace", ws)
                .exit()).isZero();
        assertThat(TestImports.rowsUnchecked(ws, "SELECT state FROM translation_run WHERE run_id = "
                + started.runId())).containsExactly("UNRESOLVED");

        Run status = run("run", "status", "--run", started.runId(), "--workspace", ws, "--json");
        assertThat(status.exit()).as(status.err()).isZero();
        JsonNode statusJson = json(status);
        assertThat(statusJson.get("state").stringValue()).isEqualTo("UNRESOLVED");
        assertThat(statusJson.get("reservation").get("unresolved").stringValue()).isNotEqualTo("0.000000");
        assertThat(statusJson.get("unresolvedCharges")).hasSize(1);
        assertThat(statusJson.get("unresolvedCharges").get(0).get("attempt").stringValue())
                .isEqualTo(started.runId() + ":1:1:TRANSLATE");

        byte[] before = Files.readAllBytes(ws.resolve("workspace.sqlite"));
        assertThat(run("run", "reconcile", "--run", started.runId(), "--attempt", "1", "--decision", "settle",
                "--reason", "missing amount", "--workspace", ws).exit()).isEqualTo(2);
        assertThat(run("run", "reconcile", "--run", started.runId(), "--attempt", "1", "--decision", "release",
                "--workspace", ws).exit()).isEqualTo(2);
        assertThat(Files.readAllBytes(ws.resolve("workspace.sqlite"))).isEqualTo(before);

        Run reconciled = run("run", "reconcile", "--run", started.runId(), "--attempt", "1", "--decision", "release",
                "--reason", "synthetic owner release", "--workspace", ws, "--json");
        assertThat(reconciled.exit()).as(reconciled.err()).isZero();
        assertThat(json(reconciled).get("alreadyApplied").booleanValue()).isFalse();
        Run repeated = run("run", "reconcile", "--run", started.runId(), "--attempt",
                started.runId() + ":1:1:TRANSLATE", "--decision", "release", "--reason", "repeat", "--workspace", ws,
                "--json");
        assertThat(repeated.exit()).as(repeated.err()).isZero();
        assertThat(json(repeated).get("alreadyApplied").booleanValue()).isTrue();
        assertThat(run("run", "reconcile", "--run", started.runId(), "--attempt", "1", "--decision", "settle",
                "--amount", "EUR:0.001000", "--reason", "conflict", "--workspace", ws).exit()).isEqualTo(2);
        assertThat(TestImports.rowsUnchecked(ws, "SELECT state || '|' || terminal_reason FROM work_item WHERE run_id = "
                + started.runId())).containsExactly("FAILED|OWNER_RECONCILED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT state FROM translation_attempt WHERE run_id = "
                + started.runId())).containsExactly("FAILED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT state FROM translation_run WHERE run_id = "
                + started.runId())).containsExactly("COMPLETED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_candidate")).containsExactly("0");
        JsonNode after = json(run("run", "status", "--run", started.runId(), "--workspace", ws, "--json"));
        assertThat(after.get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(after.get("unresolvedCharges")).isEmpty();
        assertThat(after.get("workItems").get("failures").get(0).get("reason").stringValue())
                .isEqualTo("OWNER_RECONCILED");
    }

    private static final class FailingProvider implements TranslationProvider {

        private final TranslationProvider delegate;
        private final AtomicBoolean fail;

        FailingProvider(TranslationProvider delegate, AtomicBoolean fail) {
            this.delegate = delegate;
            this.fail = fail;
        }

        @Override
        public ProviderContract contract() {
            return delegate.contract();
        }

        @Override
        public ProviderSettings settings() {
            return delegate.settings();
        }

        @Override
        public String settingsFingerprint() {
            return delegate.settingsFingerprint();
        }

        @Override
        public long measure(ProviderRequest request) {
            return delegate.measure(request);
        }

        @Override
        public PreparedRequest prepare(ProviderRequest request, VerifiedGlossary glossary) {
            return delegate.prepare(request, glossary);
        }

        @Override
        public ProviderOutcome send(PreparedRequest prepared, ConsumedPermit permit) {
            if (fail.get()) {
                throw new IllegalStateException("send crashed before the network call");
            }
            return delegate.send(prepared, permit);
        }
    }
}
