package com.github.denrzv.repertorytranslator.application.planning;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import com.github.denrzv.repertorytranslator.support.TestImports;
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
