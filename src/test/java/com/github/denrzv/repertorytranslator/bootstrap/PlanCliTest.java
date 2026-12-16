package com.github.denrzv.repertorytranslator.bootstrap;

import static com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceLock;
import com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.Run;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** In-process tests of the {@code plan} group and the glossary preview through {@link Main#execute}. */
class PlanCliTest {

    private static final String PLAN = "plan";
    private static final String PREVIEW = "preview";
    private static final String CREATE = "create";
    private static final String SHOW = "show";
    private static final String GLOSSARY = "glossary";
    private static final String APPROVE = "approve";
    private static final String DATASET = "--dataset";
    private static final String WORKSPACE = "--workspace";
    private static final String JSON = "--json";
    private static final String JSONL = "--jsonl";
    private static final String PROFILE = "--profile";
    private static final String PLAN_ID = "--plan";
    private static final String DB = "workspace.sqlite";
    private static final Path TREE = Path.of("src/test/resources/planning/plan-tree.jsonl");
    private static final Path EXAMPLE_PROFILE = Path.of("examples/estimate-profile.example.json");

    @TempDir
    Path dir;

    private Path ws;

    @BeforeEach
    void setUp() {
        ws = dir.resolve("ws");
    }

    private void importTree() {
        TestImports.importFile("jsonl", PLAN, TREE, ws);
    }

    private Run plan(String command, Object... extra) {
        List<Object> args = new ArrayList<>(List.of(PLAN, command, DATASET, PLAN, WORKSPACE, ws));
        args.addAll(Arrays.asList(extra));
        return run(args.toArray());
    }

    private Run approve(Object... extra) {
        List<Object> args = new ArrayList<>(List.of(GLOSSARY, APPROVE, "--source-language", "en",
                "--target-language", "ru", "--source-term", "stitching pain", "--target-term", "колющая боль",
                WORKSPACE, ws));
        args.addAll(Arrays.asList(extra));
        return run(args.toArray());
    }

    private byte[] database() throws IOException {
        return Files.readAllBytes(ws.resolve(DB));
    }

    @Test
    void helpListsThePlanCommandsAndCreatesNothing() {
        assertThat(run("--help").out()).contains(PLAN);
        Run help = run(PLAN, "--help");
        assertThat(help.exit()).isZero();
        assertThat(help.out()).contains(PREVIEW, CREATE, SHOW, "list");
        assertThat(run(PLAN).exit()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"plan preview --help", "plan create --help", "plan show --help", "plan list --help"})
    void subcommandHelpCreatesNothing(String command) {
        boolean existed = Files.exists(Path.of("workspace"));
        Run help = run((Object[]) command.split(" "));
        assertThat(help.exit()).isZero();
        assertThat(help.out()).startsWith("Usage:").contains("Exit codes:");
        assertThat(help.err()).isEmpty();
        assertThat(Files.exists(Path.of("workspace"))).isEqualTo(existed);
    }

    @Test
    void textPreviewShowsTheHypothesisWithTheBlockedDispatch() {
        importTree();
        Run preview = plan(PREVIEW, PROFILE, EXAMPLE_PROFILE);

        assertThat(preview.exit()).as(preview.err()).isZero();
        assertThat(preview.out()).contains("Plan preview (nothing was stored)",
                "These costs assume external processing would be permitted; the snapshot does not permit it and"
                        + " the plan is not dispatchable",
                "TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED; ESTIMATE_GRANTS_NO_PERMISSION_TO_SEND", "EXPECTED: ",
                "CONSERVATIVE: ", "First round: 11 items",
                "Dispatch: blocked: EXTERNAL_PROCESSING_NOT_PERMITTED", "AFTER_PLAN", "NO_PROVIDER_CONTACTED");
    }

    @Test
    void jsonPreviewHasTheReportFormatAndDecimalStringAmounts() {
        importTree();
        Run preview = plan(PREVIEW, PROFILE, EXAMPLE_PROFILE, JSON);
        JsonNode report = preview.json().get(PLAN);

        assertThat(report.get("reportFormat").stringValue()).isEqualTo("tp-report-v1");
        JsonNode line = report.get("estimate").get("lines").get(0);
        assertThat(line.get("cost").isString()).as("amounts are decimal strings").isTrue();
        assertThat(report.get("estimate").get("totals").toString()).contains("EXPECTED", "CONSERVATIVE");
        List<JsonNode> translation = report.get("estimate").get("lines").valueStream()
                .filter(l -> "translation".equals(l.get("role").stringValue())).toList();
        assertThat(translation).as("the example bills source text only (M4 task 9.2)").isNotEmpty()
                .allSatisfy(l -> {
                    JsonNode volume = l.get("volume");
                    assertThat(volume.get("billedCharacters").longValue())
                            .isEqualTo(volume.get("inputCodePoints").get("SOURCE").longValue());
                    assertThat(volume.get("inputCodePoints").get("CONTEXT").longValue()).isPositive();
                });
    }

    @Test
    void previewIsByteIdenticalAndEqualsTheCreatedAndShownPlan() throws IOException {
        importTree();
        byte[] before = database();
        Run first = plan(PREVIEW, PROFILE, EXAMPLE_PROFILE, JSONL);
        Run second = plan(PREVIEW, PROFILE, EXAMPLE_PROFILE, JSONL);
        Run report = plan(PREVIEW, PROFILE, EXAMPLE_PROFILE, JSON);
        assertThat(first.exit()).isZero();
        assertThat(second.out()).isEqualTo(first.out());
        assertThat(database()).as("preview writes nothing").isEqualTo(before);

        Run created = plan(CREATE, PROFILE, EXAMPLE_PROFILE, JSON);
        assertThat(created.exit()).as(created.err()).isZero();
        assertThat(created.json().get("status").stringValue()).isEqualTo("CREATED");
        assertThat(created.json().get(PLAN)).isEqualTo(report.json().get(PLAN));
        long id = created.json().get("planId").longValue();

        byte[] stored = database();
        Run shownLines = run(PLAN, SHOW, PLAN_ID, id, WORKSPACE, ws, JSONL);
        Run shown = run(PLAN, SHOW, PLAN_ID, id, WORKSPACE, ws, JSON);
        assertThat(shownLines.out()).isEqualTo(first.out());
        assertThat(shown.out()).startsWith(report.out().strip().replaceAll("}$", ""));
        assertThat(shown.json().get("currentVersions").get("memoryNewer").booleanValue()).isFalse();
        assertThat(database()).as("show writes nothing").isEqualTo(stored);

        Run again = plan(CREATE, PROFILE, EXAMPLE_PROFILE, JSON);
        assertThat(again.json().get("status").stringValue()).isEqualTo("ALREADY_PLANNED");
        assertThat(again.json().get("planId").longValue()).isEqualTo(id);
        assertThat(run(PLAN, "list", WORKSPACE, ws, JSON).json().get("plans")).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "--rank-batch-size|0|--rank-batch-size",
        "--mode|everything|mode",
        "--flat-strategy|everything|flat strategy",
        "--budget|EUR-100|budget",
        "--budget|ABC:100|not an ISO 4217 currency code",
        "--id|40|ambiguous",
        "--glossary-version|9|unknown glossary version",
        "--profile|missing.json|does not exist"})
    void invalidOptionsExitTwo(String option, String value, String message) {
        importTree();
        Run run = plan(PREVIEW, option, value);
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains(message);
    }

    @Test
    void flatStrategySegmentsIsRecordedAndAddsItemFieldsOnlyToSegmentsPlans() {
        TestImports.importFile("jsonl", "demo", Path.of("src/test/resources/fixtures/jsonl/flat.jsonl"), ws);
        Run defaultCreated = run(PLAN, CREATE, DATASET, "demo", WORKSPACE, ws, JSON);
        assertThat(defaultCreated.exit()).as(defaultCreated.err()).isZero();
        long defaultId = defaultCreated.json().get("planId").longValue();
        Run defaultShown = run(PLAN, SHOW, PLAN_ID, defaultId, WORKSPACE, ws, JSONL);
        assertThat(defaultShown.exit()).as(defaultShown.err()).isZero();
        assertThat(defaultShown.out()).doesNotContain("flatParentRowKey", "flatStrategy")
                .contains("\"strategy\":\"FLAT_PATH\"");

        Run segmentsCreated = run(PLAN, CREATE, DATASET, "demo", "--flat-strategy", "segments", WORKSPACE, ws, JSON);
        assertThat(segmentsCreated.exit()).as(segmentsCreated.err()).isZero();
        assertThat(segmentsCreated.json().get("status").stringValue()).isEqualTo("CREATED");
        long segmentsId = segmentsCreated.json().get("planId").longValue();
        Run segmentsShown = run(PLAN, SHOW, PLAN_ID, segmentsId, WORKSPACE, ws, JSONL);
        assertThat(segmentsShown.exit()).as(segmentsShown.err()).isZero();
        assertThat(segmentsShown.out()).contains("\"strategy\":\"TREE_LABEL\"", "\"flatParentRowKey\":null");
        Run segmentsReport = run(PLAN, SHOW, PLAN_ID, segmentsId, WORKSPACE, ws, JSON);
        assertThat(segmentsReport.json().get(PLAN).get("definition").get("flatStrategy").get(0).stringValue())
                .isEqualTo("SEGMENTS");
        assertThat(segmentsReport.json().get(PLAN).get("definition").get("rules").toString())
                .contains("tp-flat-seg-v1");
    }

    @Test
    void textTotalsWithoutAProfileStayVisiblyUnknown() {
        importTree();
        Run preview = plan(PREVIEW);
        assertThat(preview.exit()).as(preview.err()).isZero();
        assertThat(preview.out()).contains("EXPECTED: COMPLETE UNKNOWN (NO_PROFILE",
                "CONSERVATIVE: COMPLETE UNKNOWN (NO_PROFILE");
    }

    @Test
    void overflowingEstimateIsRejectedWithADiagnostic() throws IOException {
        importTree();
        String example = Files.readString(EXAMPLE_PROFILE);
        Path huge = dir.resolve("huge-overhead.json");
        Files.writeString(huge, example.replace("\"requestOverheadTokens\": 400",
                "\"requestOverheadTokens\": " + Long.MAX_VALUE));
        Run run = plan(PREVIEW, PROFILE, huge, JSON);
        assertThat(run.exit()).isEqualTo(3);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("the estimate is not representable").doesNotContain("Exception");
    }

    @Test
    void usageErrorsAndRejectedInput() {
        importTree();
        assertThat(plan(PREVIEW, JSON, JSONL).exit()).isEqualTo(2);
        assertThat(run(PLAN, SHOW, PLAN_ID, 99, WORKSPACE, ws).exit()).isEqualTo(2);
        Run empty = plan(CREATE, "--row", "a");
        assertThat(empty.exit()).isEqualTo(3);
        assertThat(empty.err()).contains("no scheduled item");
        Run malformed = plan(PREVIEW, PROFILE, "src/test/resources/planning/profile-malformed.json");
        assertThat(malformed.exit()).isEqualTo(3);
        assertThat(malformed.err()).contains("decimal string");
    }

    @Test
    void createIsRefusedUnderAHeldLockAndPreviewStillRuns() throws IOException {
        importTree();
        byte[] before = database();
        try (WorkspaceLock lock = new LocalWorkspaceGuard().lock(ws)) {
            assertThat(lock).isNotNull();
            Run create = plan(CREATE);
            assertThat(create.exit()).isEqualTo(3);
            assertThat(create.err()).contains("in use by another process");
            assertThat(plan(PREVIEW).exit()).isZero();
        }
        assertThat(database()).isEqualTo(before);
    }

    @Test
    void readingCommandOnAnUnmigratedWorkspaceNamesAMutatingCommand() throws SQLException {
        importTree();
        for (String table : List.of("plan_item", "effective_input", "translation_unit", "translation_plan")) {
            TestImports.execute(ws, "DROP TABLE " + table);
        }
        TestImports.execute(ws, "DELETE FROM schema_migration WHERE version = 4");

        Run list = run(PLAN, "list", WORKSPACE, ws);
        assertThat(list.exit()).isEqualTo(3);
        assertThat(list.err()).contains("needs migration 4", "plan create");
        assertThat(plan(PREVIEW).exit()).isEqualTo(3);
        assertThat(approve("--preview").exit()).isEqualTo(3);
    }

    @Test
    void glossaryPreviewReportsTheNextVersionAndWritesNothing() throws IOException {
        importTree();
        assertThat(plan(CREATE).exit()).isZero();
        byte[] before = database();

        Run json = approve("--preview", JSON);
        assertThat(json.exit()).as(json.err()).isZero();
        assertThat(json.json().get("wouldCreateVersion").intValue()).isEqualTo(1);
        assertThat(json.json().get("plans").get(0).get("affectedItems").longValue()).isEqualTo(2);
        Run lines = approve("--preview", JSONL);
        assertThat(lines.out().lines()).hasSize(3);
        assertThat(approve("--preview").out()).contains("would create version 1", "2 gaps, 1 supplied");
        assertThat(database()).isEqualTo(before);
        assertThat(run(GLOSSARY, "list", WORKSPACE, ws, JSON).json().get("version").intValue()).isZero();

        assertThat(approve(JSONL).exit()).as("--jsonl requires --preview").isEqualTo(2);
        assertThat(approve("--preview", JSON, JSONL).exit()).isEqualTo(2);
        assertThat(approve().exit()).isZero();
        Run duplicate = run(GLOSSARY, APPROVE, "--source-language", "en", "--target-language", "ru",
                "--source-term", "Stitching  pain", "--target-term", "другая", WORKSPACE, ws, "--preview");
        assertThat(duplicate.exit()).isEqualTo(2);
        assertThat(duplicate.err()).contains("retire it first");
    }
}
