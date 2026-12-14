package com.github.denrzv.repertorytranslator.application.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.MatchForm;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Task 2.2: the plan dispatch context reads rights, evidence and glossary approval now. */
class PlanContextLoaderTest {

    private static final String MEM_A = "mem-a";
    private static final String MEM_B = "mem-b";

    @TempDir
    Path workspace;

    @Test
    void snapshotWithUnknownRights() {
        ProviderPlans.importTree(workspace);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);

        PlanDispatchContext context = ProviderPlans.context(workspace, plan.planId());

        assertThat(context.plan().planDigest()).isEqualTo(plan.digest());
        assertThat(context.externalProcessing()).isEqualTo(RightsDecision.UNKNOWN);
        assertThat(context.planProblems()).extracting(Refusal::reason)
                .containsExactly(RefusalReason.EXTERNAL_PROCESSING_NOT_PERMITTED);
        assertThat(context.items()).isNotEmpty().allSatisfy(i -> assertThat(i.eligibility())
                .extracting(Refusal::reason).containsExactly(RefusalReason.ITEM_NOT_ELIGIBLE));
        assertThat(context.translationRole()).isNull();
    }

    @Test
    void permittedPlanHasNoProblemsAndKeepsItsInputs() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace,
                ProviderPlans.EXAMPLE_PROFILE);

        PlanDispatchContext context = ProviderPlans.context(workspace, plan.planId());

        assertThat(context.planProblems()).isEmpty();
        assertThat(context.items()).isNotEmpty().allSatisfy(i -> {
            assertThat(i.eligibility()).isEmpty();
            assertThat(i.item().input().effectiveInputId()).hasSize(64);
        });
        assertThat(context.items()).extracting(i -> i.item().unit().sourceText()).contains("anxiety", "waking");
        assertThat(context.translationRole().provider()).isEqualTo("example-mt");
        assertThat(context.items()).extracting(i -> i.item().position()).isSorted();
    }

    @Test
    void evidenceRejectedAfterPlanning() {
        TestMemory.importMemoryFixture(MEM_A, workspace, ProviderPlans.PERMITTED, "cross-dataset-reuse=permitted");
        TestMemory.build(MEM_A, workspace);
        TestMemory.importMemoryFixture(MEM_B, workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(MEM_B, workspace, null);
        PlanDispatchContext before = ProviderPlans.context(workspace, plan.planId());
        PlanDispatchContext.ContextItem hinted = before.items().stream()
                .filter(i -> !i.item().input().hints().isEmpty()).findFirst().orElseThrow();
        assertThat(hinted.hints()).isEmpty();

        String hint = hinted.item().input().hints().getFirst();
        List<String> evidence = TestMemory.lookup(MEM_B, workspace).row(hinted.item().rowKey()).result().forms()
                .stream().filter(f -> f.text().equals(hint)).map(MatchForm::evidenceIds).findFirst().orElseThrow();
        evidence.forEach(id -> TestMemory.decide(DecisionKind.REJECT, id, "test", false, workspace));

        PlanDispatchContext after = ProviderPlans.context(workspace, plan.planId());
        PlanDispatchContext.ContextItem item = after.items().stream()
                .filter(i -> i.item().position() == hinted.item().position()).findFirst().orElseThrow();
        assertThat(item.hints()).extracting(Refusal::reason).contains(RefusalReason.HINT_EVIDENCE_NOT_ACTIVE);
        assertThat(after.itemProblems(List.of(item.item().position()), false, true)).extracting(Refusal::reason)
                .contains(RefusalReason.HINT_EVIDENCE_NOT_ACTIVE);
        assertThat(after.itemProblems(List.of(item.item().position()), false, false))
                .as("hints matter only when the provider transmits them").isEmpty();
    }

    @Test
    void glossaryEntryRetiredAfterPlanning() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        String entry = ProviderPlans.approve(workspace, "stitching pain", "колющая боль").entryId();
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);
        PlanDispatchContext before = ProviderPlans.context(workspace, plan.planId());
        List<Integer> withEntry = before.items().stream()
                .filter(i -> !i.item().input().glossary().isEmpty()).map(i -> i.item().position()).toList();
        assertThat(withEntry).isNotEmpty();
        assertThat(before.itemProblems(withEntry, true, false)).isEmpty();

        ProviderPlans.retire(workspace, entry);

        assertThat(ProviderPlans.context(workspace, plan.planId()).itemProblems(withEntry, true, false))
                .extracting(Refusal::reason).containsOnly(RefusalReason.GLOSSARY_ENTRY_NOT_APPROVED);
    }
}
