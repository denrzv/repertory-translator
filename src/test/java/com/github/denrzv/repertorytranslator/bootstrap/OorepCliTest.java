package com.github.denrzv.repertorytranslator.bootstrap;

import static com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.Run;
import com.github.denrzv.repertorytranslator.support.OorepFixture;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** In-process OOREP import CLI checks and the synthetic end-to-end pipeline. */
class OorepCliTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String IMPORT = "import";
    private static final String ADAPTER = "--adapter";
    private static final String OOREP = "oorep";
    private static final String DATASET = "--dataset";
    private static final String PUBLICUM = OorepFixture.PUBLICUM;
    private static final String INPUT = "--input";
    private static final String WORKSPACE = "--workspace";
    private static final String JSON = "--json";
    private static final String PLAN = "plan";
    private static final String CREATE = "create";
    private static final String SHOW = "show";

    @TempDir
    Path dir;

    private Path ws;

    @BeforeEach
    void setUp() {
        ws = dir.resolve("ws");
    }

    private Run importOorep(Path input, String dataset, Object... extra) {
        List<Object> args = new java.util.ArrayList<>(List.of(IMPORT, ADAPTER, OOREP, DATASET, dataset, INPUT, input,
                WORKSPACE, ws));
        args.addAll(List.of(extra));
        return run(args.toArray());
    }

    private Path fixtureData(String name) throws IOException {
        return Files.createDirectory(dir.resolve(name));
    }

    private void assertNothingPublished() {
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM dataset_snapshot")).containsExactly("0");
    }

    @Test
    void sidecarIsRejectedWithExitThreeAndNothingIsModified() throws IOException {
        Path input = OorepFixture.base().buildIn(fixtureData("wal-data"));
        Path wal = Files.createFile(input.resolveSibling(OorepFixture.FILE_NAME + "-wal"));
        byte[] before = Files.readAllBytes(input);

        Run run = importOorep(input, PUBLICUM);

        assertThat(run.exit()).isEqualTo(3);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("repertory: the source is not a stable snapshot: a -wal file exists beside it");
        assertThat(Files.readAllBytes(input)).isEqualTo(before);
        assertThat(wal).isEmptyFile();
        assertNothingPublished();
    }

    @Test
    void schemaDriftIsRejectedWithExitThreeNamingTableAndColumn() throws IOException {
        Path input = OorepFixture.base().extraRubricColumn().buildIn(fixtureData("drift-data"));

        Run run = importOorep(input, PUBLICUM);

        assertThat(run.exit()).isEqualTo(3);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("repertory: schema drift: unexpected column rubric.extra_note")
                .doesNotContain("Head", "Sleep");
        assertNothingPublished();
    }

    @Test
    void unknownRepertoryIsRejectedWithExitThree() throws IOException {
        Path input = OorepFixture.base().buildIn(fixtureData("unknown-data"));

        Run run = importOorep(input, "boericke");

        assertThat(run.exit()).isEqualTo(3);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("repertory: the source has no repertory boericke");
        assertNothingPublished();
    }

    @Test
    void blankFullpathIsRejectedWithExitThreeNamingRowidOnly() throws IOException {
        Path input = OorepFixture.base().addPublicumRubric(8, 3, "   ").buildIn(fixtureData("blank-data"));

        Run run = importOorep(input, PUBLICUM);

        assertThat(run.exit()).isEqualTo(3);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).contains("repertory: rubric.fullpath is blank at rowid 5")
                .doesNotContain("Head", "Sleep");
        assertNothingPublished();
    }

    @Test
    void syntheticPipelineImportsCoversPlansChapterMocksRunsAndExports() throws IOException {
        Path data = fixtureData("pipeline-data");
        Path input = OorepFixture.base().buildIn(data);
        byte[] before = Files.readAllBytes(input);

        Run imported = importOorep(input, PUBLICUM, "--rights", "external-processing=permitted", JSON);
        assertThat(imported.exit()).as(imported.err()).isZero();
        assertThat(MAPPER.readTree(imported.out()).get("reference").stringValue())
                .startsWith("publicum:oorep:1:");

        Run coverage = run("coverage", DATASET, PUBLICUM, WORKSPACE, ws, JSON);
        assertThat(coverage.exit()).as(coverage.err()).isZero();
        JsonNode coverageJson = MAPPER.readTree(coverage.out());
        assertThat(coverageJson.get("scopes")).hasSize(1);
        assertThat(coverageJson.get("scopes").get(0).get("scope").stringValue()).isEqualTo("ALL");
        assertThat(coverageJson.get("scopes").get(0).get("rows").longValue()).isEqualTo(3);

        Run plan = run(PLAN, CREATE, DATASET, PUBLICUM, "--chapter", "3", WORKSPACE, ws, JSON);
        assertThat(plan.exit()).as(plan.err()).isZero();
        JsonNode planJson = MAPPER.readTree(plan.out());
        long planId = planJson.get("planId").longValue();
        JsonNode selection = planJson.get("plan").get("selection");
        assertThat(selection.get("selected").longValue()).isEqualTo(2);
        assertThat(selection.get("scheduled").longValue()).isEqualTo(2);

        Run start = run("run", "start", "--plan", planId, "--provider", "mock", WORKSPACE, ws, JSON);
        assertThat(start.exit()).as(start.err()).isZero();
        long runId = MAPPER.readTree(start.out()).get("runId").longValue();

        Path output = Files.createDirectory(dir.resolve("export")).resolve("results.jsonl");
        Run exported = run("run", "export", "--run", runId, "--output", output, WORKSPACE, ws, JSON);
        assertThat(exported.exit()).as(exported.err()).isZero();
        List<String> lines = Files.readAllLines(output);
        assertThat(lines).isNotEmpty();
        Set<Long> nativeIds = new HashSet<>();
        for (String line : lines) {
            JsonNode row = MAPPER.readTree(line);
            assertThat(row.get("snapshotRef").stringValue()).startsWith("publicum:oorep:1:");
            assertThat(row.get("nativeId").isIntegralNumber()).isTrue();
            nativeIds.add(row.get("nativeId").longValue());
        }
        assertThat(nativeIds).isNotEmpty().doesNotContain(0L).allMatch(id -> id == 1L || id == 2L);
        assertThat(Files.readAllBytes(input)).isEqualTo(before);
        try (var entries = Files.list(data)) {
            assertThat(entries.map(p -> p.getFileName().toString()).toList())
                    .containsExactly(OorepFixture.FILE_NAME);
        }
    }

    @Test
    void segmentsStrategyExportsAssembledTargetPathsFromSyntheticOorep() throws IOException {
        Path data = fixtureData("segments-data");
        String parentPath = OorepFixture.HEAD_PATH;
        String childPath = parentPath + ", deep";
        String grandchildPath = childPath + ", night";
        Path input = OorepFixture.base()
                .addPublicumRubric(11, 3, childPath)
                .addPublicumRubric(12, 3, grandchildPath)
                .buildIn(data);
        Run imported = importOorep(input, PUBLICUM, "--rights", "external-processing=permitted", JSON);
        assertThat(imported.exit()).as(imported.err()).isZero();
        Run plan = run(PLAN, CREATE, DATASET, PUBLICUM, "--chapter", "3", "--flat-strategy", "segments",
                WORKSPACE, ws, JSON);
        assertThat(plan.exit()).as(plan.err()).isZero();
        long planId = MAPPER.readTree(plan.out()).get("planId").longValue();

        Run shown = run(PLAN, SHOW, "--plan", planId, WORKSPACE, ws, "--jsonl");
        assertThat(shown.exit()).as(shown.err()).isZero();
        Map<String, JsonNode> planItems = new java.util.LinkedHashMap<>();
        for (String line : shown.out().lines().toList()) {
            JsonNode item = MAPPER.readTree(line);
            planItems.put(item.get("rowKey").stringValue(), item);
        }
        assertThat(planItems).hasSize(4);
        List<String> parentKeys = new java.util.ArrayList<>();
        String childKey = null;
        String grandchildKey = null;
        for (Map.Entry<String, JsonNode> entry : planItems.entrySet()) {
            JsonNode item = entry.getValue();
            assertThat(item.get("strategy").stringValue()).isEqualTo("TREE_LABEL");
            String source = item.get("sourceText").stringValue();
            if (source.equals(parentPath)) {
                parentKeys.add(entry.getKey());
                assertThat(item.get("flatParentRowKey").isNull()).isTrue();
            } else if (source.equals(childPath)) {
                childKey = entry.getKey();
            } else if (source.equals(grandchildPath)) {
                grandchildKey = entry.getKey();
            }
        }
        assertThat(parentKeys).hasSize(2);
        String childParentKey = planItems.get(childKey).get("flatParentRowKey").stringValue();
        assertThat(parentKeys).contains(childParentKey);
        assertThat(planItems.get(grandchildKey).get("flatParentRowKey").stringValue()).isEqualTo(childKey);
        String parentKey = childParentKey;

        Run start = run("run", "start", "--plan", planId, "--provider", "mock", WORKSPACE, ws, JSON);
        assertThat(start.exit()).as(start.err()).isZero();
        long runId = MAPPER.readTree(start.out()).get("runId").longValue();
        Path output = Files.createDirectory(dir.resolve("segments-export")).resolve("results.jsonl");
        Run exported = run("run", "export", "--run", runId, "--output", output, WORKSPACE, ws, JSON);
        assertThat(exported.exit()).as(exported.err()).isZero();
        Map<String, JsonNode> rows = new java.util.LinkedHashMap<>();
        for (String line : Files.readAllLines(output)) {
            JsonNode row = MAPPER.readTree(line);
            rows.put(row.get("rowKey").stringValue(), row);
        }
        String parentTarget = MockProvider.translate("ru", parentPath);
        String childTarget = MockProvider.translate("ru", "deep");
        String grandchildTarget = MockProvider.translate("ru", "night");
        assertThat(parentKeys).allSatisfy(key ->
                assertThat(rows.get(key).get("targetPath").stringValue()).isEqualTo(parentTarget));
        assertThat(rows.get(parentKey).get("targetPath").stringValue()).isEqualTo(parentTarget);
        assertThat(rows.get(childKey).get("targetText").stringValue()).isEqualTo(childTarget);
        assertThat(rows.get(childKey).get("targetPath").stringValue()).isEqualTo(parentTarget + ", " + childTarget);
        assertThat(rows.get(grandchildKey).get("targetText").stringValue()).isEqualTo(grandchildTarget);
        assertThat(rows.get(grandchildKey).get("targetPath").stringValue())
                .isEqualTo(parentTarget + ", " + childTarget + ", " + grandchildTarget);
    }
}
