package com.github.denrzv.repertorytranslator.application.planning;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.application.glossary.GlossaryService;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/** Scenarios of the segment strategy for flat paths (translation-planning). */
class FlatSegmentPlanTest {

    @TempDir
    Path workspace;

    @TempDir
    Path data;

    private static String flatRow(String dataset, String key, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + key
                + "\", \"structure\": \"FLAT_PATH\", \"sourceLanguage\": \"en\", \"sourceText\": \"" + text + "\"}";
    }

    private void importRows(String dataset, List<String> rows) throws IOException {
        Path input = data.resolve(dataset + ".jsonl");
        Files.writeString(input, String.join("\n", rows) + "\n");
        TestImports.importFile("jsonl", dataset, input, workspace);
    }

    private PlanService.Rendered preview(String dataset, String flatStrategy)
            throws IOException {
        Plans.Request request = new Plans.Request();
        request.dataset = dataset;
        request.flatStrategy = flatStrategy;
        return Plans.service().preview(request.build(workspace));
    }

    private static Map<String, JsonNode> byRowKey(PlanService.Rendered plan) {
        Map<String, JsonNode> items = new LinkedHashMap<>();
        for (String json : plan.itemJsons()) {
            JsonNode node = Plans.json(json);
            items.put(node.get("rowKey").stringValue(), node);
        }
        return items;
    }

    private static String segmentUnitId(List<String> context, String text) {
        return TranslationUnit.of("en", "ru", Strategy.TREE_LABEL, context, text).unitId();
    }

    @Test
    void nodesWithExistingAndMissingParentsGetDerivedUnits() throws IOException {
        String dataset = "segments";
        importRows(dataset, List.of(flatRow(dataset, "r1", "Sleep"),
                flatRow(dataset, "r2", "Sleep, deep"),
                flatRow(dataset, "r3", "Sleep, deep, menses, during"),
                flatRow(dataset, "r4", "Sleep, dreams, banquet, of being at a")));

        PlanService.Rendered plan = preview(dataset, "segments");
        Map<String, JsonNode> items = byRowKey(plan);

        assertThat(items.keySet()).containsExactlyInAnyOrder("r1", "r2", "r3", "r4");
        assertThat(items.values()).allSatisfy(item ->
                assertThat(item.get("strategy").stringValue()).isEqualTo("TREE_LABEL"));
        assertThat(items.get("r1").get("unitId").stringValue())
                .isEqualTo(segmentUnitId(List.of(), "Sleep"));
        assertThat(items.get("r1").has("flatParentRowKey")).isTrue();
        assertThat(items.get("r1").get("flatParentRowKey").isNull()).isTrue();
        assertThat(items.get("r2").get("unitId").stringValue())
                .isEqualTo(segmentUnitId(List.of("Sleep"), "deep"));
        assertThat(items.get("r2").get("flatParentRowKey").stringValue()).isEqualTo("r1");
        assertThat(items.get("r3").get("unitId").stringValue())
                .isEqualTo(segmentUnitId(List.of("Sleep, deep"), "menses, during"));
        assertThat(items.get("r3").get("flatParentRowKey").stringValue()).isEqualTo("r2");
        assertThat(items.get("r4").get("unitId").stringValue())
                .isEqualTo(segmentUnitId(List.of("Sleep"), "dreams, banquet, of being at a"));
        assertThat(items.get("r4").get("flatParentRowKey").stringValue()).isEqualTo("r1");
        JsonNode report = Plans.json(plan.reportJson());
        assertThat(report.get("definition").get("flatStrategy").get(0).stringValue()).isEqualTo("SEGMENTS");
        assertThat(report.get("definition").get("rules").toString()).contains("tp-flat-seg-v1");
        assertThat(report.get("pinned").get("rules").toString()).contains("tp-flat-seg-v1");
    }

    @Test
    void duplicatePathsChooseTheLowestSourcePositionAsParent() throws IOException {
        String dataset = "duplicate-parents";
        importRows(dataset, List.of(flatRow(dataset, "a", "Sleep"),
                flatRow(dataset, "b", "Sleep"),
                flatRow(dataset, "c", "Sleep, deep"),
                flatRow(dataset, "d", "Sleep, deep"),
                flatRow(dataset, "e", "Sleep, deep, during")));

        Map<String, JsonNode> items = byRowKey(preview(dataset, "segments"));

        assertThat(items.get("c").get("flatParentRowKey").stringValue()).isEqualTo("a");
        assertThat(items.get("d").get("flatParentRowKey").stringValue()).isEqualTo("a");
        assertThat(items.get("e").get("flatParentRowKey").stringValue()).isEqualTo("c");
        assertThat(items.get("e").get("unitId").stringValue())
                .isEqualTo(segmentUnitId(List.of("Sleep, deep"), "during"));
        assertThat(items.get("c").get("unitId").stringValue())
                .isEqualTo(items.get("d").get("unitId").stringValue());
    }

    @Test
    void commasInsideParenthesesAreNotTopLevelSeparators() throws IOException {
        String dataset = "parentheses";
        importRows(dataset, List.of(flatRow(dataset, "p1", "Sleep (deep, night)"),
                flatRow(dataset, "p2", "Sleep (deep, night), during"),
                flatRow(dataset, "p3", "Sleep, chill (mania-a-potu)"),
                flatRow(dataset, "p4", "Sleep, chill (mania-a-potu), during")));

        Map<String, JsonNode> items = byRowKey(preview(dataset, "segments"));

        assertThat(items.get("p2").get("unitId").stringValue())
                .isEqualTo(segmentUnitId(List.of("Sleep (deep, night)"), "during"));
        assertThat(items.get("p2").get("flatParentRowKey").stringValue()).isEqualTo("p1");
        assertThat(items.get("p3").get("flatParentRowKey").isNull()).isTrue();
        assertThat(items.get("p3").get("unitId").stringValue())
                .isEqualTo(segmentUnitId(List.of(), "Sleep, chill (mania-a-potu)"));
        assertThat(items.get("p4").get("unitId").stringValue())
                .isEqualTo(segmentUnitId(List.of("Sleep, chill (mania-a-potu)"), "during"));
        assertThat(items.get("p4").get("flatParentRowKey").stringValue()).isEqualTo("p3");
    }

    @Test
    void storedTranslationUnitStrategyMatchesTheUnitIdentityForSegmentPlans() throws Exception {
        String dataset = "segments-stored";
        importRows(dataset, List.of(flatRow(dataset, "r1", "Sleep"), flatRow(dataset, "r2", "Sleep, deep")));
        Plans.Request request = new Plans.Request();
        request.dataset = dataset;
        request.flatStrategy = "segments";
        PlanService.Created created = Plans.service().create(request.build(workspace));
        List<JsonNode> items = created.plan().itemJsons().stream().map(Plans::json).toList();
        List<String> stored = TestImports.rows(workspace, "SELECT u.strategy FROM translation_unit u"
                + " JOIN plan_item i ON i.unit_id = u.unit_id WHERE i.plan_id = " + created.planId()
                + " ORDER BY i.position");

        assertThat(items).hasSize(2).allSatisfy(item ->
                assertThat(item.get("strategy").stringValue()).isEqualTo("TREE_LABEL"));
        assertThat(stored).hasSameSizeAs(items).containsOnly("TREE_LABEL");
        for (int index = 0; index < items.size(); index++) {
            assertThat(stored.get(index)).isEqualTo(items.get(index).get("strategy").stringValue());
        }
    }

    @Test
    void parentedSegmentRowsNeverReuseWholePathMemoryOrTransmitHints() throws IOException {
        TestMemory.importMemoryFixture("mem-segments", workspace);
        TestMemory.build("mem-segments", workspace);
        Plans.Request request = new Plans.Request();
        request.dataset = "mem-segments";
        request.flatStrategy = "segments";
        PlanService.Rendered plan = Plans.service().preview(request.build(workspace));
        Map<String, JsonNode> items = byRowKey(plan);

        JsonNode child = items.get("g-child");
        assertThat(child.get("route").stringValue()).isEqualTo("PROVIDER");
        assertThat(child.get("memoryDecision").stringValue()).isEqualTo("REUSABLE");
        assertThat(child.get("memoryTier").stringValue()).isNotEqualTo("NONE");
        assertThat(child.get("memoryResultSha256").stringValue()).hasSize(64);
        assertThat(child.get("reuseText").isNull()).isTrue();
        assertThat(child.get("reuseEvidenceIds").isNull()).isTrue();
        assertThat(child.get("hintsTransmitted").intValue()).isZero();
        assertThat(child.get("hintsExcludedByRights").intValue()).isZero();
        assertThat(child.get("flatParentRowKey").stringValue()).isEqualTo("g-root");
        assertThat(child.get("strategy").stringValue()).isEqualTo("TREE_LABEL");
        assertThat(child.get("eligibility").get("localApply").stringValue()).isEqualTo("NOT_APPLICABLE");

        JsonNode root = items.get("g-root");
        assertThat(root.get("route").stringValue()).isEqualTo("MEMORY");
        assertThat(root.get("memoryDecision").stringValue()).isEqualTo("REUSABLE");
        assertThat(root.get("reuseText").stringValue()).isEqualTo("Сон");
        assertThat(root.get("reuseEvidenceIds").isArray()).isTrue();
        assertThat(root.get("reuseEvidenceIds").isEmpty()).isFalse();
        assertThat(root.get("hintsTransmitted").intValue()).isZero();
        assertThat(root.get("flatParentRowKey").isNull()).isTrue();
        assertThat(root.get("eligibility").get("localApply").stringValue()).isEqualTo("ELIGIBLE");

        JsonNode routes = Plans.json(plan.reportJson()).get("routes");
        assertThat(routes.get("byRoute").get("MEMORY").longValue()).isEqualTo(1);
        assertThat(routes.get("byRoute").get("PROVIDER").longValue()).isEqualTo(1);
        assertThat(routes.get("byMemoryDecision").get("REUSABLE").longValue()).isEqualTo(2);
    }

    @Test
    void memoryOnlySegmentsRouteParentedChildToUnmatchedAndKeepRootMemory() throws IOException {
        TestMemory.importMemoryFixture("mem-segments", workspace);
        TestMemory.build("mem-segments", workspace);
        Plans.Request request = new Plans.Request();
        request.dataset = "mem-segments";
        request.flatStrategy = "segments";
        request.memoryOnly = true;
        Map<String, JsonNode> items = byRowKey(Plans.service().preview(request.build(workspace)));

        JsonNode child = items.get("g-child");
        assertThat(child.get("route").stringValue()).isEqualTo("UNMATCHED");
        assertThat(child.get("memoryDecision").stringValue()).isEqualTo("REUSABLE");
        assertThat(child.get("reuseText").isNull()).isTrue();
        assertThat(child.get("reuseEvidenceIds").isNull()).isTrue();
        assertThat(child.get("hintsTransmitted").intValue()).isZero();
        assertThat(child.get("eligibility").get("localApply").stringValue()).isEqualTo("NOT_APPLICABLE");

        JsonNode root = items.get("g-root");
        assertThat(root.get("route").stringValue()).isEqualTo("MEMORY");
        assertThat(root.get("reuseText").stringValue()).isEqualTo("Сон");
    }

    @Test
    void glossaryTermOnlyInTheParentAppliesOnlyToTheRootSegmentUnit() throws IOException {
        String dataset = "glossary-segments";
        importRows(dataset, List.of(flatRow(dataset, "r1", "Sleep"), flatRow(dataset, "r2", "Sleep, deep")));
        Plans.Request request = new Plans.Request();
        request.dataset = dataset;
        request.flatStrategy = "segments";
        Map<String, JsonNode> before = byRowKey(Plans.service().preview(request.build(workspace)));

        new GlossaryService(TestMemory.mutation(), TestMemory.STORAGE).approve(new GlossaryService.ApproveRequest(
                "en", "ru", "sleep", "сон", null, null, null, workspace));
        Map<String, JsonNode> after = byRowKey(Plans.service().preview(request.build(workspace)));

        assertThat(after.get("r1").get("glossaryEntryIds").toString()).isEqualTo("[\"g1\"]");
        assertThat(after.get("r2").get("glossaryEntryIds").toString()).isEqualTo("[]");
        assertThat(after.get("r1").get("unitId")).isEqualTo(before.get("r1").get("unitId"));
        assertThat(after.get("r1").get("effectiveInputId")).isNotEqualTo(before.get("r1").get("effectiveInputId"));
        assertThat(after.get("r2").get("effectiveInputId")).isEqualTo(before.get("r2").get("effectiveInputId"));
    }

    @Test
    void explicitTreesRemainTreeLabelUnitsUnderSegments() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.flatStrategy = "segments";
        PlanService.Rendered plan = Plans.service().preview(request.build(workspace));

        List<JsonNode> items = plan.itemJsons().stream().map(Plans::json).toList();
        assertThat(items).isNotEmpty().allSatisfy(item -> {
            assertThat(item.get("strategy").stringValue()).isEqualTo("TREE_LABEL");
            assertThat(item.has("flatParentRowKey")).isFalse();
        });
        JsonNode report = Plans.json(plan.reportJson());
        assertThat(report.get("definition").get("flatStrategy").get(0).stringValue()).isEqualTo("SEGMENTS");
    }

    @Test
    void explicitPathStrategyMatchesTheDefaultDefinitionAndUnits() throws IOException {
        String dataset = "explicit-path";
        importRows(dataset, List.of(flatRow(dataset, "r1", "Sleep"),
                flatRow(dataset, "r2", "Sleep, deep")));
        PlanService.Rendered byDefault = preview(dataset, null);
        PlanService.Rendered explicitPath = preview(dataset, "path");

        assertThat(explicitPath).isEqualTo(byDefault);
        assertThat(explicitPath.itemJsons()).allSatisfy(json -> {
            JsonNode item = Plans.json(json);
            assertThat(item.get("strategy").stringValue()).isEqualTo("FLAT_PATH");
            assertThat(item.has("flatParentRowKey")).isFalse();
        });
        JsonNode definition = Plans.json(byDefault.reportJson()).get("definition");
        assertThat(definition.has("flatStrategy")).isFalse();
        assertThat(definition.get("rules").toString()).doesNotContain("tp-flat-seg-v1");
    }
}
