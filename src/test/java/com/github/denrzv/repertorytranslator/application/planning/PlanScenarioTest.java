package com.github.denrzv.repertorytranslator.application.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.memory.EvidenceDecisionService;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.support.SynthesisFixture;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/** The remaining {@code translation-planning} scenarios: scopes, selectors, identity and source integrity. */
class PlanScenarioTest {

    private static final String SYNTHESIS = "synthesis";
    private static final String ROW_KEY = "rowKey";
    private static final String MEM_A = "mem-a";
    private static final String MEM_B = "mem-b";
    private static final List<String> SOURCE_TABLES = List.of("dataset_snapshot", "source_chapter", "source_rubric",
            "rubric_path", "source_remedy_link", "source_reference_record", "import_anomaly");

    @TempDir
    Path workspace;

    @TempDir
    Path data;

    private PlanService.Rendered preview(Plans.Request request) {
        return Plans.service().preview(request.build(workspace));
    }

    private static List<String> keys(PlanService.Rendered plan) {
        return plan.itemJsons().stream().map(i -> Plans.json(i).get(ROW_KEY).stringValue()).toList();
    }

    private void importSynthesis() throws IOException {
        TestImports.importFile(SYNTHESIS, SYNTHESIS, SynthesisFixture.base().buildIn(data), workspace);
    }

    private Plans.Request synthesis() {
        Plans.Request request = new Plans.Request();
        request.dataset = SYNTHESIS;
        return request;
    }

    @Test
    void oldSymptomsAreExcludedByDefaultAndIncludedOnRequest() throws IOException {
        importSynthesis();
        assertThat(keys(preview(synthesis()))).as("schedulable main-scope gaps").containsExactlyInAnyOrder("r3", "r5");

        Plans.Request all = synthesis();
        all.allScopes = true;
        assertThat(keys(preview(all))).contains("r1", "r15", "r16");

        Plans.Request chapter = synthesis();
        chapter.chapters = List.of("43");
        assertThatThrownBy(() -> preview(chapter)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("outside the working scope").hasMessageContaining("--all-scopes");
        chapter.allScopes = true;
        assertThat(keys(preview(chapter))).containsExactlyInAnyOrder("r15", "r16");
    }

    @Test
    void remedyDataStaysOutsideThePlanAndTheSnapshotIsUnchanged() throws IOException, SQLException {
        importSynthesis();
        List<String> before = dump();
        Plans.Request all = synthesis();
        all.allScopes = true;
        PlanService.Created created = Plans.service().create(all.build(workspace));

        assertThat(dump()).as("source tables, remedy links included, are unchanged").isEqualTo(before);
        List<String> rubricKeys = TestImports.rows(workspace, "SELECT row_key FROM source_rubric");
        assertThat(keys(created.plan())).allSatisfy(k -> assertThat(rubricKeys).contains(k));
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM plan_item i WHERE NOT EXISTS (SELECT 1"
                + " FROM source_rubric r WHERE r.snapshot_id = i.snapshot_id AND r.row_key = i.row_key)"))
                .containsExactly("0");
        JsonNode paths = Plans.json(created.plan().reportJson()).get("paths");
        assertThat(paths.get("remedyLinked").stringValue()).isEqualTo("APPLICABLE");
    }

    @Test
    void filtersIntersectAcrossTypesAndUniteWithinOne() {
        Plans.importTree(workspace);
        Plans.Request intersect = new Plans.Request();
        intersect.chapters = List.of("5");
        intersect.terms = List.of("waking");
        assertThat(keys(preview(intersect))).containsExactly("c2");

        Plans.Request unite = new Plans.Request();
        unite.rows = List.of("d1", "d2", "d1");
        assertThat(keys(preview(unite))).containsExactlyInAnyOrder("d1", "d2");

        Plans.Request subtree = new Plans.Request();
        subtree.subtrees = List.of("c1");
        assertThat(keys(preview(subtree))).as("the subtree root is included").containsExactlyInAnyOrder("c1", "c2",
                "c3");
    }

    @Test
    void unknownSelectorsAndSnapshotsAreInvalidRequests() {
        Plans.importTree(workspace);
        Plans.Request row = new Plans.Request();
        row.rows = List.of("zz");
        assertThatThrownBy(() -> preview(row)).isInstanceOf(InvalidRequest.class).hasMessageContaining("zz");

        Plans.Request snapshot = new Plans.Request();
        assertThatThrownBy(() -> Plans.service().preview(new PlanRequest(Plans.DATASET, "plan:jsonl:1:00",
                PlanRequest.Filters.none(false), null, false, null, null, null, null, null, null, workspace)))
                .isInstanceOf(InvalidRequest.class);
        snapshot.dataset = "absent";
        assertThatThrownBy(() -> preview(snapshot)).isInstanceOf(InvalidRequest.class);
    }

    @Test
    void onlyConflictingGapsAndHistoricalRevisions() {
        TestMemory.importMemoryFixture(MEM_A, workspace);
        TestMemory.build(MEM_A, workspace);
        Plans.Request conflict = new Plans.Request();
        conflict.dataset = MEM_A;
        conflict.decisions = List.of("conflict");
        PlanService.Rendered conflicts = preview(conflict);
        assertThat(conflicts.items()).isEqualTo(1);
        assertThat(Plans.json(conflicts.itemJsons().getFirst()).get("memoryDecision").stringValue())
                .isEqualTo("CONFLICT");

        Plans.Request revision = new Plans.Request();
        revision.dataset = MEM_A;
        PlanService.Rendered atOne = preview(revision);
        TestMemory.importMemoryFixture(MEM_B, workspace);
        TestMemory.build(MEM_B, workspace);
        revision.revision = 1L;
        assertThat(preview(revision)).as("pinned to the historical revision").isEqualTo(atOne);
    }

    @Test
    void identicalPathsShareAUnit() throws IOException {
        Path input = data.resolve("twins.jsonl");
        Files.writeString(input, String.join("\n",
                twin("a", "1", null, "Head"), twin("a1", "2", "1", "pain"),
                twin("b", "3", null, "Head"), twin("b1", "4", "3", "pain")) + "\n");
        TestImports.importFile("jsonl", "twins", input, workspace);
        Plans.Request request = new Plans.Request();
        request.dataset = "twins";
        PlanService.Rendered plan = preview(request);
        List<String> units = new ArrayList<>();
        plan.itemJsons().forEach(i -> units.add(Plans.json(i).get("unitId").stringValue()));

        assertThat(units).hasSize(4);
        assertThat(units.stream().distinct()).hasSize(2);
        assertThat(Plans.json(plan.reportJson()).get("routes").get("effectiveInputs").longValue()).isEqualTo(2);
    }

    private static String twin(String key, String id, String parent, String text) {
        return "{\"datasetId\": \"twins\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\""
                + (parent == null ? "" : ", \"parentId\": \"" + parent + "\"")
                + ", \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\", \"sourceText\": \"" + text
                + "\"}";
    }

    @Test
    void rightsAndTransmittedHintsAreInTheIdentity(@TempDir Path other) {
        TestMemory.importMemoryFixture(MEM_A, workspace, "external-processing=permitted",
                "cross-dataset-reuse=permitted");
        TestMemory.build(MEM_A, workspace);
        TestMemory.importMemoryFixture(MEM_B, workspace);
        TestMemory.importMemoryFixture(MEM_A, other, "external-processing=denied", "cross-dataset-reuse=permitted");
        TestMemory.build(MEM_A, other);
        TestMemory.importMemoryFixture(MEM_B, other);
        Plans.Request request = new Plans.Request();
        request.dataset = MEM_B;

        String hinted = Plans.service().preview(request.build(workspace)).digest();
        String excluded = Plans.service().preview(request.build(other)).digest();
        assertThat(hinted).as("a changed transmitted hint changes the digest").isNotEqualTo(excluded);

        Path permitted = other.resolveSibling(other.getFileName() + "-permitted");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", Plans.DATASET, Plans.TREE, permitted,
                null, null, List.of("external-processing=permitted")));
        Plans.importTree(other);
        assertThat(Plans.service().preview(new Plans.Request().build(permitted)).digest())
                .as("the snapshot rights are in the identity")
                .isNotEqualTo(Plans.service().preview(new Plans.Request().build(other)).digest());
    }

    @Test
    void planUnchangedByALaterRejection() {
        TestMemory.importMemoryFixture(MEM_A, workspace, "cross-dataset-reuse=permitted");
        TestMemory.build(MEM_A, workspace);
        TestMemory.importMemoryFixture(MEM_B, workspace);
        Plans.Request request = new Plans.Request();
        request.dataset = MEM_B;
        PlanService.Created created = Plans.service().create(request.build(workspace));
        String evidence = Plans.json(created.plan().itemJsons().getFirst()).get("reuseEvidenceIds").get(0)
                .stringValue();

        new EvidenceDecisionService(TestMemory.mutation(), TestMemory.STORAGE).decide(
                new EvidenceDecisionService.Request(DecisionKind.REJECT, evidence, "test", false, workspace));

        PlanQueryService.Shown shown = Plans.queries().show(created.planId(), workspace);
        assertThat(shown.itemJsons()).isEqualTo(created.plan().itemJsons());
        assertThat(shown.plan().reportJson()).isEqualTo(created.plan().reportJson());
        assertThat(shown.currentVersions().memoryNewer()).isTrue();
        assertThat(preview(request).digest()).as("a new plan sees the rejection").isNotEqualTo(created.plan().digest());
    }

    private List<String> dump() throws SQLException {
        List<String> rows = new ArrayList<>();
        for (String table : SOURCE_TABLES) {
            TestImports.rows(workspace, "SELECT * FROM " + table + " ORDER BY rowid").forEach(r -> rows.add(table
                    + "|" + r));
        }
        return rows;
    }
}
