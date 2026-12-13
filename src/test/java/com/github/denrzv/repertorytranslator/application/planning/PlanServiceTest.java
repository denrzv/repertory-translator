package com.github.denrzv.repertorytranslator.application.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.glossary.GlossaryService;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/** Service tests for the {@code translation-planning} scenarios on the synthetic fixtures. */
class PlanServiceTest {

    private static final String DATABASE = "workspace.sqlite";
    private static final String ROW_KEY = "rowKey";
    private static final String ROUTE = "route";
    private static final String COMPLETE = "complete";
    private static final String SELECTION = "selection";
    private static final String ELIGIBILITY = "eligibility";
    private static final String ESTIMATE = "estimate";
    private static final String MEM_A = "mem-a";
    private static final String MEM_B = "mem-b";
    private static final String PERMITTED = "external-processing=permitted";

    @TempDir
    Path workspace;

    private PlanService.Rendered preview(Plans.Request request) {
        return Plans.service().preview(request.build(workspace));
    }

    private static List<JsonNode> items(PlanService.Rendered plan) {
        return plan.itemJsons().stream().map(Plans::json).toList();
    }

    private static List<String> keys(PlanService.Rendered plan) {
        return items(plan).stream().map(i -> i.get(ROW_KEY).stringValue()).toList();
    }

    private static long stage(JsonNode report, int index) {
        return report.get("paths").get("stages").get(index).get(COMPLETE).longValue();
    }

    @Test
    void selectedRowsReconcileWithScheduledPreservedAndExcluded() {
        Plans.importTree(workspace);
        PlanService.Rendered plan = preview(new Plans.Request());
        JsonNode s = Plans.json(plan.reportJson()).get(SELECTION);

        assertThat(s.get("selected").longValue()).isEqualTo(21);
        assertThat(s.get("scheduled").longValue() + s.get("preserved").longValue() + s.get("excluded").longValue())
                .isEqualTo(21);
        assertThat(s.get("preserved").longValue()).as("supplied labels are never scheduled").isEqualTo(6);
        assertThat(s.get("excludedByReason").toString()).contains("DUPLICATE_NATIVE_ID", "AMBIGUOUS_PARENT");
        assertThat(keys(plan)).doesNotContain("a", "a11", "b12", "f1", "f2", "f3", "f4")
                .contains("a1", "b1", "b11", "c1", "c2", "c3", "d", "d1", "d2", "e1", "e2");
        assertThat(items(plan)).allSatisfy(i -> assertThat(i.get("labelState").stringValue()).isEqualTo("MISSING"));
    }

    @Test
    void unknownRightsBlockDispatchAndStateTheEstimationHypothesis() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.profile = Plans.PROFILE;
        JsonNode report = Plans.json(preview(request).reportJson());

        assertThat(report.get(ELIGIBILITY).get("dispatchable").booleanValue()).isFalse();
        assertThat(report.get(ELIGIBILITY).get("dispatchBlockReason").stringValue())
                .isEqualTo("EXTERNAL_PROCESSING_NOT_PERMITTED");
        JsonNode estimate = report.get(ESTIMATE);
        assertThat(estimate.get("dispatchHypothesis").stringValue()).isEqualTo("TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED");
        assertThat(estimate.get("permission").stringValue()).isEqualTo("ESTIMATE_GRANTS_NO_PERMISSION_TO_SEND");
        assertThat(estimate.get("dispatchable").booleanValue()).isFalse();
        assertThat(report.get("snapshot").get("rights").get("externalProcessing").stringValue()).isEqualTo("UNKNOWN");
        assertThat(report.get("notices").toString()).contains("NO_PROVIDER_CONTACTED", "ESTIMATE_NOT_BILL",
                "PLANNING_TIME_ELIGIBILITY_ONLY");
    }

    @Test
    void permittedSnapshotIsDispatchableWithoutHypothesis() {
        TestImports.importService().importSnapshot(new com.github.denrzv.repertorytranslator.application.importing
                .ImportRequest("jsonl", Plans.DATASET, Plans.TREE, workspace, null, null, List.of(PERMITTED)));
        Plans.Request request = new Plans.Request();
        request.profile = Plans.PROFILE;
        request.budget = "EUR:100.00";
        JsonNode report = Plans.json(preview(request).reportJson());

        assertThat(report.get(ELIGIBILITY).get("dispatchable").booleanValue()).isTrue();
        assertThat(report.get(ESTIMATE).has("dispatchHypothesis")).isFalse();
        assertThat(report.get(ELIGIBILITY).get("counts").get("remoteTranslation").get("ELIGIBLE").longValue())
                .isEqualTo(11);
        assertThat(report.get(ESTIMATE).get("budget").toString()).contains("EUR");
    }

    @Test
    void projectionStagesAndFirstRound() {
        Plans.importTree(workspace);
        JsonNode report = Plans.json(preview(new Plans.Request()).reportJson());

        assertThat(stage(report, 0)).as("CURRENT").isEqualTo(3);
        assertThat(stage(report, 1)).as("AFTER_MEMORY without memory").isEqualTo(3);
        assertThat(stage(report, 2)).as("AFTER_PLAN: every path except the 4 excluded rows").isEqualTo(17);
        assertThat(report.get("paths").get("hypothetical").isNull()).isTrue();
        assertThat(report.get("firstRound").get("items").longValue()).isEqualTo(11);
    }

    @Test
    void roundsOfOneRankSoleGapsFirst() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.batch = 1;
        List<JsonNode> items = items(preview(request));

        // b1 completes itself and the labeled b12; a1 completes itself and the labeled a11 (PRD example).
        assertThat(items.subList(0, 2)).extracting(i -> i.get(ROW_KEY).stringValue()).containsExactly("b1", "a1");
        assertThat(items.get(0).get("credit").intValue()).isEqualTo(2);
        assertThat(items).extracting(i -> i.get("round").intValue()).doesNotHaveDuplicates();
    }

    @Test
    void subtreeSelectionLeavesItsGapAncestorUnscheduled() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.subtrees = List.of("d1");
        PlanService.Rendered plan = preview(request);

        assertThat(keys(plan)).containsExactly("d1");
        assertThat(items(plan).getFirst().get("credit").intValue()).as("ancestor d stays a gap").isZero();
        JsonNode report = Plans.json(plan.reportJson());
        assertThat(stage(report, 2)).isEqualTo(stage(report, 0));
    }

    @Test
    void ambiguousNativeIdsAreRefusedWithTheirRowKeys() {
        Plans.importTree(workspace);
        Plans.Request integerAndText = new Plans.Request();
        integerAndText.ids = List.of("40");
        assertThatThrownBy(() -> preview(integerAndText)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("ambiguous").hasMessageContaining("e1").hasMessageContaining("e2");

        Plans.Request byRowKey = new Plans.Request();
        byRowKey.rows = List.of("e2");
        assertThat(keys(preview(byRowKey))).containsExactly("e2");
    }

    @Test
    void termFilterMatchesWordSequencesIgnoringCase() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.terms = List.of("Stitching PAIN");
        PlanService.Rendered plan = preview(request);

        assertThat(keys(plan)).containsExactlyInAnyOrder("b1", "b11");
        assertThat(Plans.json(plan.reportJson()).get(SELECTION).get("preserved").longValue()).as("b12").isEqualTo(1);
    }

    @Test
    void translateAllSchedulesSuppliedRowsWithoutChangingThem() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.mode = "translate-all";
        PlanService.Rendered plan = preview(request);
        JsonNode s = Plans.json(plan.reportJson()).get(SELECTION);

        assertThat(s.get("preserved").longValue()).isZero();
        assertThat(s.get("suppliedScheduledUnchanged").longValue()).isEqualTo(6);
        assertThat(keys(plan)).contains("a", "a11", "b12");
        assertThat(items(plan)).filteredOn(i -> i.get(ROW_KEY).stringValue().equals("a")).first()
                .satisfies(i -> assertThat(i.get("labelState").stringValue()).isEqualTo("SUPPLIED"));
    }

    @Test
    void memoryOnlyPlanSendsNothingAndProjectsNoProviderWork() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.memoryOnly = true;
        request.profile = Plans.PROFILE;
        PlanService.Rendered plan = preview(request);
        JsonNode report = Plans.json(plan.reportJson());

        assertThat(items(plan)).allSatisfy(i -> assertThat(i.get(ROUTE).stringValue()).isEqualTo("UNMATCHED"));
        assertThat(stage(report, 2)).isEqualTo(stage(report, 1));
        assertThat(report.get("paths").get("hypothetical").get(COMPLETE).longValue()).isEqualTo(17);
        assertThat(report.get("memoryOnlyConstraints").toString()).contains("DISABLED");
        assertThat(report.get(ESTIMATE).get("lines")).allSatisfy(l -> assertThat(l.get("state").stringValue())
                .isEqualTo("ZERO_NO_OPERATIONS"));
    }

    @Test
    void crossDatasetReuseIsNotExternalProcessing() {
        TestMemory.importMemoryFixture(MEM_A, workspace, "external-processing=denied",
                "cross-dataset-reuse=permitted");
        TestMemory.build(MEM_A, workspace);
        TestMemory.importMemoryFixture(MEM_B, workspace, PERMITTED);
        Plans.Request request = new Plans.Request();
        request.dataset = MEM_B;
        PlanService.Rendered plan = preview(request);
        JsonNode routes = Plans.json(plan.reportJson()).get("routes");

        assertThat(routes.get("byRoute").get("MEMORY").longValue()).isEqualTo(3);
        assertThat(routes.get("hintsTransmitted").longValue()).isZero();
        assertThat(routes.get("hintsExcludedByRights").longValue()).isEqualTo(3);
        assertThat(items(plan)).filteredOn(i -> i.get(ROUTE).stringValue().equals("MEMORY")).allSatisfy(i -> {
            assertThat(i.get(ELIGIBILITY).get("localApply").stringValue()).isEqualTo("ELIGIBLE");
            assertThat(i.get(ELIGIBILITY).get("remoteVerification").stringValue())
                    .isEqualTo("BLOCKED:EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED");
        });
    }

    @Test
    void hintsFromPermittedEvidenceAreTransmitted() {
        TestMemory.importMemoryFixture(MEM_A, workspace, PERMITTED, "cross-dataset-reuse=permitted");
        TestMemory.build(MEM_A, workspace);
        TestMemory.importMemoryFixture(MEM_B, workspace, PERMITTED);
        Plans.Request request = new Plans.Request();
        request.dataset = MEM_B;
        JsonNode routes = Plans.json(preview(request).reportJson()).get("routes");

        assertThat(routes.get("hintsTransmitted").longValue()).isPositive();
        assertThat(routes.get("hintsExcludedByRights").longValue()).isZero();
    }

    @Test
    void glossaryEntryChangesTheEffectiveInputButNotTheUnit() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.rows = List.of("b1");
        JsonNode before = items(preview(request)).getFirst();
        new GlossaryService(TestMemory.mutation(), TestMemory.STORAGE).approve(new GlossaryService.ApproveRequest(
                "en", "ru", "stitching pain", "колющая боль", null, null, null, workspace));
        JsonNode after = items(preview(request)).getFirst();

        assertThat(after.get("unitId")).isEqualTo(before.get("unitId"));
        assertThat(after.get("effectiveInputId")).isNotEqualTo(before.get("effectiveInputId"));
        assertThat(after.get("glossaryEntryIds").toString()).isEqualTo("[\"g1\"]");

        request.glossaryVersion = 0;
        assertThat(items(preview(request)).getFirst()).as("pinned version 0").isEqualTo(before);
    }

    @Test
    void previewAndCreateAgreeAndCreationIsIdempotent() throws IOException {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.profile = Plans.PROFILE;
        byte[] database = Files.readAllBytes(workspace.resolve(DATABASE));
        PlanService.Rendered preview = preview(request);
        assertThat(Files.readAllBytes(workspace.resolve(DATABASE))).as("preview writes nothing").isEqualTo(database);
        assertThat(preview(request)).as("repeated preview").isEqualTo(preview);

        PlanService.Created created = Plans.service().create(request.build(workspace));
        assertThat(created.status()).isEqualTo(PlanService.CREATED);
        assertThat(created.plan()).isEqualTo(preview);

        PlanService.Created again = Plans.service().create(request.build(workspace));
        assertThat(again.status()).isEqualTo(PlanService.ALREADY_PLANNED);
        assertThat(again.planId()).isEqualTo(created.planId());

        byte[] stored = Files.readAllBytes(workspace.resolve(DATABASE));
        PlanQueryService.Shown shown = Plans.queries().show(created.planId(), workspace);
        assertThat(shown.plan().reportJson()).isEqualTo(preview.reportJson());
        assertThat(shown.itemJsons()).isEqualTo(preview.itemJsons());
        assertThat(Files.readAllBytes(workspace.resolve(DATABASE))).as("show writes nothing").isEqualTo(stored);
        assertThat(Plans.queries().list(workspace)).hasSize(1);
    }

    @Test
    void emptyPlansAreNotStored() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.rows = List.of("a");
        assertThatThrownBy(() -> Plans.service().create(request.build(workspace)))
                .isInstanceOf(InputRejected.class).hasMessageContaining("no scheduled item");
        assertThat(Plans.queries().list(workspace)).isEmpty();
    }

    @Test
    void storedPlanIsUnchangedByLaterMemoryAndGlossaryChanges() {
        TestMemory.importMemoryFixture(MEM_A, workspace, "cross-dataset-reuse=permitted");
        TestMemory.build(MEM_A, workspace);
        TestMemory.importMemoryFixture(MEM_B, workspace);
        Plans.Request request = new Plans.Request();
        request.dataset = MEM_B;
        PlanService.Created created = Plans.service().create(request.build(workspace));

        TestMemory.importMemoryFixture("mem-de", workspace);
        TestMemory.build(MEM_A, workspace);
        new GlossaryService(TestMemory.mutation(), TestMemory.STORAGE).approve(new GlossaryService.ApproveRequest(
                "en", "ru", "night", "ночью", null, null, null, workspace));

        PlanQueryService.Shown shown = Plans.queries().show(created.planId(), workspace);
        assertThat(shown.plan().reportJson()).isEqualTo(created.plan().reportJson());
        assertThat(shown.itemJsons()).isEqualTo(created.plan().itemJsons());
        assertThat(shown.currentVersions().glossaryNewer()).isTrue();
        assertThat(shown.currentVersions().latestGlossaryVersion()).isEqualTo(1);
    }

    @Test
    void unknownPlanIsAnInvalidRequest() {
        Plans.importTree(workspace);
        assertThatThrownBy(() -> Plans.queries().show(99, workspace)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("unknown plan 99");
    }

    @Test
    void invalidOptionsAreInvalidRequests() {
        Plans.importTree(workspace);
        Map<String, java.util.function.Consumer<Plans.Request>> cases = new TreeMap<>();
        cases.put("--rank-batch-size", r -> r.batch = 0);
        cases.put("glossary version", r -> r.glossaryVersion = 5);
        cases.put("memory revision", r -> r.revision = 7L);
        cases.put("does not exist", r -> r.profile = workspace.resolve("missing.json"));
        List<String> failures = new ArrayList<>();
        cases.forEach((message, change) -> {
            Plans.Request request = new Plans.Request();
            change.accept(request);
            assertThatThrownBy(() -> preview(request)).isInstanceOf(InvalidRequest.class)
                    .hasMessageContaining(message);
            failures.add(message);
        });
        assertThat(failures).hasSize(4);
    }

    @Test
    void malformedProfileIsRejectedInput() {
        Plans.importTree(workspace);
        Plans.Request request = new Plans.Request();
        request.profile = Path.of("src/test/resources/planning/profile-malformed.json");
        assertThatThrownBy(() -> preview(request)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("perMillion").hasMessageContaining("decimal string");
    }
}
