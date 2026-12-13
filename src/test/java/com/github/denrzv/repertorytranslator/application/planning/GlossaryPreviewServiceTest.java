package com.github.denrzv.repertorytranslator.application.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.glossary.GlossaryService;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The {@code glossary} delta scenarios of design D10. */
class GlossaryPreviewServiceTest {

    private static final String TERM = "stitching pain";
    private static final String TARGET = "колющая боль";
    private static final String EN = "en";
    private static final String RU = "ru";
    private static final Path DATABASE = Path.of("workspace.sqlite");

    @TempDir
    Path workspace;

    private final GlossaryPreviewService preview = new GlossaryPreviewService(TestMemory.STORAGE);

    private GlossaryService glossary() {
        return new GlossaryService(TestMemory.mutation(), TestMemory.STORAGE);
    }

    private GlossaryService.ApproveRequest approval(String term, String target, String targetLanguage,
            String dataset) {
        return new GlossaryService.ApproveRequest(EN, targetLanguage, term, target, dataset, null, null, workspace);
    }

    private GlossaryPreviewService.Preview previewApproval() {
        return preview.approve(approval(TERM, TARGET, RU, null), false);
    }

    @Test
    void approvalAffectsGapsAndSuppliedRowsAndWritesNothing() throws IOException {
        Plans.importTree(workspace);
        glossary().approve(approval("anxiety", "тревога", RU, null));
        byte[] before = Files.readAllBytes(workspace.resolve(DATABASE));

        GlossaryPreviewService.Preview p = previewApproval();

        assertThat(p.readVersion()).isEqualTo(1);
        assertThat(p.wouldCreateVersion()).isEqualTo(2);
        assertThat(p.snapshots()).singleElement().satisfies(s -> {
            assertThat(s.gaps()).isEqualTo(2);
            assertThat(s.supplied()).isEqualTo(1);
        });
        assertThat(p.rows()).extracting(GlossaryPreviewService.AffectedRow::rowKey)
                .containsExactlyInAnyOrder("b1", "b11", "b12");
        assertThat(p.notices()).contains(GlossaryPreviewService.SUPPLIED_LABELS_UNCHANGED,
                GlossaryPreviewService.NOT_AUTHORIZED);
        assertThat(Files.readAllBytes(workspace.resolve(DATABASE))).isEqualTo(before);
        assertThat(glossary().list(null, workspace).version()).isEqualTo(1);
    }

    @Test
    void datasetScopedEntryReportsOnlyItsDataset() throws IOException {
        Plans.importTree(workspace);
        Path other = workspace.resolveSibling(workspace.getFileName() + "-other.jsonl");
        Files.writeString(other, Files.readString(Plans.TREE).replace("\"datasetId\": \"plan\"",
                "\"datasetId\": \"other\""));
        TestImports.importFile("jsonl", "other", other, workspace);
        Files.delete(other);
        GlossaryPreviewService.Preview p = preview.approve(approval(TERM, TARGET, RU, "other"), false);

        assertThat(p.snapshots()).extracting(GlossaryPreviewService.SnapshotCounts::dataset).containsOnly("other");
    }

    @Test
    void retirementAffectsRowsWhereTheEntryAppliesAndOnlyPlansThatListIt() {
        Plans.importTree(workspace);
        glossary().approve(approval("night", "ночью", RU, null));
        Plans.Request request = new Plans.Request();
        long pinnedBefore = Plans.service().create(request.build(workspace)).planId();
        GlossaryEntry entry = glossary().approve(approval(TERM, TARGET, RU, null));
        long pinnedAfter = Plans.service().create(request.build(workspace)).planId();

        GlossaryPreviewService.Preview p = preview.retire(entry.entryId(), "test", false, workspace);

        assertThat(p.rows()).hasSize(3);
        assertThat(p.plans()).singleElement().satisfies(plan -> {
            assertThat(plan.planId()).isEqualTo(pinnedAfter).isNotEqualTo(pinnedBefore);
            assertThat(plan.affectedItems()).isEqualTo(2);
            assertThat(plan.versionsBehind()).isZero();
        });
    }

    @Test
    void olderPlanIsReportedWithItsPinnedVersion() {
        Plans.importTree(workspace);
        long plan = Plans.service().create(new Plans.Request().build(workspace)).planId();
        for (String term : List.of("one", "two", "three")) {
            glossary().approve(approval(term, term, RU, null));
        }

        GlossaryPreviewService.Preview p = previewApproval();

        assertThat(p.readVersion()).isEqualTo(3);
        assertThat(p.plans()).singleElement().satisfies(a -> {
            assertThat(a.planId()).isEqualTo(plan);
            assertThat(a.pinnedGlossaryVersion()).isZero();
            assertThat(a.versionsBehind()).isEqualTo(3);
            assertThat(a.affectedItems()).as("b1 and b11").isEqualTo(2);
        });
    }

    @Test
    void otherTargetLanguageAffectsNoPlan() {
        Plans.importTree(workspace);
        Plans.service().create(new Plans.Request().build(workspace));

        GlossaryPreviewService.Preview p = preview.approve(approval(TERM, "stechender Schmerz", "de", null), false);

        assertThat(p.plans()).isEmpty();
        assertThat(p.rows()).isEmpty();
        assertThat(p.notices()).contains(GlossaryPreviewService.TARGET_NOT_PLANNED);
    }

    @Test
    void previewRefusesWhatTheChangeRefuses() {
        Plans.importTree(workspace);
        glossary().approve(approval(TERM, TARGET, RU, null));

        assertThatThrownBy(() -> preview.approve(approval(TERM, "другая", RU, null), false))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("retire it first");
        assertThatThrownBy(() -> preview.retire("g9", "test", false, workspace))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("unknown glossary entry g9");
    }

    @Test
    void approvalCommittedAfterAPreviewCreatesTheNextVersion() {
        Plans.importTree(workspace);
        GlossaryPreviewService.Preview p = previewApproval();
        glossary().approve(approval("anxiety", "тревога", RU, null));

        GlossaryEntry entry = glossary().approve(approval(TERM, TARGET, RU, null));

        assertThat(p.wouldCreateVersion()).isEqualTo(1);
        assertThat(entry.approvedInVersion()).isEqualTo(2);
    }
}
