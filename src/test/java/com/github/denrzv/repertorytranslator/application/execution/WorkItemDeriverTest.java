package com.github.denrzv.repertorytranslator.application.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.github.denrzv.repertorytranslator.adapter.out.deepl.DeepLProvider;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.ProviderQueries;
import com.github.denrzv.repertorytranslator.application.provider.RequestBuilder;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent.PlanItem;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent.Unbuilt;
import com.github.denrzv.repertorytranslator.domain.execution.Run;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.MockSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Task 3.2: disjoint work items in plan order account for every scheduled plan item. */
class WorkItemDeriverTest {

    private static final String DIGEST = "d".repeat(64);
    private static final String FINGERPRINT = "a".repeat(64);
    private static final DeepLSettings DEEPL = new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", 50,
            131_072, true, 3, 10, 30, 60, 1_048_576);
    private static final ProviderSettingsFile DEEPL_SETTINGS = new ProviderSettingsFile(DispatchSettings.DEFAULT,
            new MockSettings(), DEEPL, null);

    @TempDir
    Path workspace;

    private static TranslationUnit unit(String source) {
        return TranslationUnit.of("en", "ru", Strategy.FLAT_PATH, List.of(), source);
    }

    private static EffectiveInput input(String source) {
        return EffectiveInput.of(unit(source).unitId(), List.of(), List.of());
    }

    private static PlanItem item(int position, String rowKey, Route route, TranslationUnit unit,
            EffectiveInput input) {
        String local = route == Route.MEMORY ? "ELIGIBLE" : "NOT_APPLICABLE";
        String remote = route == Route.PROVIDER ? "ELIGIBLE" : "NOT_APPLICABLE";
        String verify = route == Route.UNMATCHED ? "NOT_APPLICABLE" : "ELIGIBLE";
        return new PlanItem(position, rowKey, route, unit, input.effectiveInputId(), local, remote, verify,
                route == Route.MEMORY ? "reused text" : null, route == Route.MEMORY ? List.of("ev-1") : null);
    }

    private static RequestItem requestItem(String key, String source, String effectiveInputId, int position) {
        return new RequestItem(key, effectiveInputId, "en", "ru", Strategy.FLAT_PATH, source, List.of(), List.of(),
                List.of(), 0, List.of(), List.of(position));
    }

    private static ExecutionContextContent unmatchedContext(int count) {
        ProviderContract contract = new ProviderContract(ProviderName.MOCK, "mock-v1", LocalDate.of(2026, 12, 14),
                List.of("mock-rule-v1"), null);
        List<PlanItem> items = new ArrayList<>(count);
        List<EffectiveInput> inputs = new ArrayList<>(count);
        for (int position = 1; position <= count; position++) {
            TranslationUnit unit = unit("source-" + position);
            EffectiveInput input = input("source-" + position);
            inputs.add(input);
            items.add(item(position, "row-" + position, Route.UNMATCHED, unit, input));
        }
        return new ExecutionContextContent(4, DIGEST, "plan@1", true, 1, 0, ProviderName.MOCK, contract,
                FINGERPRINT, FINGERPRINT, null, null, items, inputs, List.of(), List.of());
    }

    private static ExecutionContextContent allCategoriesContext() {
        ProviderContract contract = new ProviderContract(ProviderName.MOCK, "mock-v1", LocalDate.of(2026, 12, 14),
                List.of("mock-rule-v1"), null);
        TranslationUnit firstUnit = unit("first");
        EffectiveInput first = input("first");
        TranslationUnit thirdUnit = unit("third");
        EffectiveInput third = input("third");
        TranslationUnit fourthUnit = unit("fourth");
        EffectiveInput fourth = input("fourth");
        TranslationUnit fifthUnit = unit("fifth");
        EffectiveInput fifth = input("fifth");
        TranslationUnit sixthUnit = unit("sixth");
        EffectiveInput sixth = input("sixth");
        List<PlanItem> items = List.of(
                item(1, "row-1", Route.PROVIDER, firstUnit, first),
                item(2, "row-2", Route.PROVIDER, firstUnit, first),
                item(3, "row-3", Route.PROVIDER, thirdUnit, third),
                item(4, "row-4", Route.PROVIDER, fourthUnit, fourth),
                item(5, "row-5", Route.MEMORY, fifthUnit, fifth),
                item(6, "row-6", Route.UNMATCHED, sixthUnit, sixth));
        String requestId = ProviderRequest.id(DIGEST, ProviderName.MOCK, FINGERPRINT, 1);
        RequestItem requestItem = new RequestItem("k1", first.effectiveInputId(), "en", "ru", Strategy.FLAT_PATH,
                "first", List.of(), List.of(), List.of(), 0, List.of(), List.of(1, 2));
        ProviderRequest request = new ProviderRequest(requestId, ProviderName.MOCK, 1, "en", "ru",
                List.of(requestItem), null);
        List<Unbuilt> unbuilt = List.of(
                new Unbuilt(List.of(3), third.effectiveInputId(), RequestBuilder.OVERSIZED, 100, 40),
                new Unbuilt(List.of(4), fourth.effectiveInputId(), "EXTERNAL_PROCESSING_NOT_PERMITTED", 0, 0));
        return new ExecutionContextContent(4, DIGEST, "plan@1", false, 1, 0, ProviderName.MOCK, contract,
                FINGERPRINT, FINGERPRINT, null, null, items,
                List.of(first, third, fourth, fifth, sixth), List.of(request), unbuilt);
    }

    @Test
    void coversAllFiveDisjointCategoriesInPlanOrderAndReconciles() {
        ExecutionContextContent content = allCategoriesContext();

        WorkItemDeriver.Derived derived = WorkItemDeriver.derive(content);

        assertThat(derived.items()).extracting(i -> i.kind()).containsExactly(WorkItemKind.DISPATCH,
                WorkItemKind.OVERSIZED, WorkItemKind.BLOCKED, WorkItemKind.APPLY, WorkItemKind.UNMATCHED);
        assertThat(derived.items()).extracting(i -> i.position()).containsExactly(1, 2, 3, 4, 5);
        assertThat(derived.items()).allSatisfy(i -> assertThat(i.state()).isEqualTo(WorkItemState.PENDING));
        assertThat(derived.memberships()).extracting(WorkItemDeriver.Membership::planPositions)
                .containsExactly(List.of(1, 2), List.of(3), List.of(4), List.of(5), List.of(6));
        assertThat(derived.items().get(0).targetId()).isEqualTo(content.requests().getFirst().requestId());
        assertThat(derived.items().get(1).targetId()).isEqualTo("row-3");
        assertThat(derived.items().get(2).targetId()).isEqualTo("row-4");
        assertThat(derived.items().get(3).targetId()).isEqualTo(content.planItems().get(4).effectiveInputId());
        assertThat(derived.items().get(4).targetId()).isEqualTo("row-6");
        WorkItemDeriver.Accounting accounting = derived.accounting();
        assertThat(accounting.scheduledPlanItems()).isEqualTo(6);
        assertThat(accounting.workItemCount()).isEqualTo(5);
        assertThat(accounting.scheduled(WorkItemKind.DISPATCH)).isEqualTo(2);
        assertThat(accounting.scheduled(WorkItemKind.APPLY)).isEqualTo(1);
        assertThat(accounting.scheduled(WorkItemKind.BLOCKED)).isEqualTo(1);
        assertThat(accounting.scheduled(WorkItemKind.OVERSIZED)).isEqualTo(1);
        assertThat(accounting.scheduled(WorkItemKind.UNMATCHED)).isEqualTo(1);
        assertThat(accounting.workItemsByKind().get(WorkItemKind.DISPATCH)).isEqualTo(1);
        assertThat(accounting.reconciles()).isTrue();
        assertThat(WorkItemDeriver.derive(content)).isEqualTo(derived);
        assertThatThrownBy(() -> derived.memberships().getFirst().planPositions().add(9))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void workItemMembershipLookupIsBoundedAfterDerivation() {
        int count = 10_000;
        ExecutionContextContent content = unmatchedContext(count);
        WorkItemDeriver.Derived derived = WorkItemDeriver.derive(content);

        assertThat(derived.items()).hasSize(count);
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            for (int round = 0; round < 10; round++) {
                for (int position = 1; position <= count; position++) {
                    assertThat(derived.planPositions(position)).containsExactly(position);
                }
            }
        });
        assertThatThrownBy(() -> derived.planPositions(0))
                .isInstanceOf(java.util.NoSuchElementException.class);
        assertThatThrownBy(() -> derived.planPositions(count + 1))
                .isInstanceOf(java.util.NoSuchElementException.class);
    }

    @Test
    void sourceRowsForRequestAreReturnedInPlanOrder() {
        ProviderContract contract = new ProviderContract(ProviderName.MOCK, "mock-v1", LocalDate.of(2026, 12, 14),
                List.of("mock-rule-v1"), null);
        TranslationUnit firstUnit = unit("first");
        EffectiveInput first = input("first");
        TranslationUnit secondUnit = unit("second");
        EffectiveInput second = input("second");
        TranslationUnit thirdUnit = unit("third");
        EffectiveInput third = input("third");
        List<PlanItem> items = List.of(
                item(1, "row-1", Route.PROVIDER, firstUnit, first),
                item(2, "row-2", Route.PROVIDER, secondUnit, second),
                item(3, "row-3", Route.PROVIDER, thirdUnit, third));
        String requestId = ProviderRequest.id(DIGEST, ProviderName.MOCK, FINGERPRINT, 1);
        List<RequestItem> requestItems = List.of(
                requestItem("k1", "third", third.effectiveInputId(), 3),
                requestItem("k2", "first", first.effectiveInputId(), 1),
                requestItem("k3", "second", second.effectiveInputId(), 2));
        ProviderRequest request = new ProviderRequest(requestId, ProviderName.MOCK, 1, "en", "ru", requestItems, null);
        ExecutionContextContent content = new ExecutionContextContent(4, DIGEST, "plan@1", false, 1, 0,
                ProviderName.MOCK, contract, FINGERPRINT, FINGERPRINT, null, null, items,
                List.of(first, second, third), List.of(request), List.of());

        assertThat(content.sourceRowsForRequest(requestId).keySet()).containsExactly(1, 2, 3);
        assertThat(content.sourceRowsForRequest(requestId)).containsExactly(
                java.util.Map.entry(1, "row-1"), java.util.Map.entry(2, "row-2"),
                java.util.Map.entry(3, "row-3"));
    }

    @Test
    void oversizedProviderItemBecomesAnOversizedWorkItemNotDropped() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);
        DeepLSettings small = new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", 50, 50, true, 3, 10,
                30, 60, 1_048_576);
        ProviderSettingsFile settings = new ProviderSettingsFile(DispatchSettings.DEFAULT, new MockSettings(), small,
                null);
        ExecutionContextBuilder.Build build = build(plan.planId(), ProviderName.DEEPL, settings);

        assertThat(build.content().unbuilt()).anySatisfy(entry -> assertThat(entry.reason())
                .isEqualTo(RequestBuilder.OVERSIZED));
        WorkItemDeriver.Derived derived = WorkItemDeriver.derive(build.content());
        var oversized = derived.items().stream().filter(i -> i.kind() == WorkItemKind.OVERSIZED).toList();
        assertThat(oversized).isNotEmpty().allSatisfy(item -> {
            int position = derived.planPositions(item.position()).getFirst();
            assertThat(item.targetId()).isEqualTo(build.content().planItem(position).orElseThrow().rowKey());
        });
        assertThat(derived.accounting().scheduled(WorkItemKind.OVERSIZED)).isPositive();
        assertThat(derived.accounting().scheduledPlanItems()).isEqualTo(build.content().planItems().size());
        assertThat(derived.accounting().reconciles()).isTrue();
        assertCoveredExactlyOnce(build.content(), derived);
    }

    @Test
    void memoryOnlyPlanRecordsEveryUnmatchedItemAsAWorkItem() {
        ProviderPlans.importTree(workspace);
        PlanService.Created created = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
                new JsonProfileReader(), new JsonReportCodec()).create(request(ProviderPlans.DATASET, workspace,
                true));
        ExecutionContextBuilder.Build build = build(created.planId(), ProviderName.MOCK, null);

        assertThat(build.content().requests()).isEmpty();
        WorkItemDeriver.Derived derived = WorkItemDeriver.derive(build.content());
        assertThat(derived.items()).hasSize(build.content().planItems().size())
                .allSatisfy(item -> assertThat(item.kind()).isEqualTo(WorkItemKind.UNMATCHED));
        assertThat(derived.accounting().scheduled(WorkItemKind.UNMATCHED))
                .isEqualTo(build.content().planItems().size());
        assertThat(derived.accounting().reconciles()).isTrue();
        assertCoveredExactlyOnce(build.content(), derived);
        assertThat(derived.memberships()).extracting(m -> m.planPositions().getFirst()).isSorted();
    }

    @Test
    void blockedProviderItemsBecomeBlockedWorkItemsInPlanOrder() {
        ProviderPlans.importTree(workspace);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);
        ExecutionContextBuilder.Build build = build(plan.planId(), ProviderName.DEEPL, DEEPL_SETTINGS);

        assertThat(build.content().requests()).isEmpty();
        assertThat(build.content().unbuilt()).allMatch(u -> "EXTERNAL_PROCESSING_NOT_PERMITTED"
                .equals(u.reason()));
        WorkItemDeriver.Derived derived = WorkItemDeriver.derive(build.content());
        assertThat(derived.items()).hasSize(build.content().planItems().size())
                .allSatisfy(item -> assertThat(item.kind()).isEqualTo(WorkItemKind.BLOCKED));
        assertThat(derived.items()).extracting(i -> i.targetId()).containsExactlyElementsOf(
                build.content().planItems().stream().map(PlanItem::rowKey).toList());
        assertCoveredExactlyOnce(build.content(), derived);
    }

    @Test
    void mixedMemoryAndProviderPlanIsStoredInPlanOrderAndReconciles() throws Exception {
        TestMemory.importMemoryFixture("mem-a", workspace, ProviderPlans.PERMITTED,
                "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", workspace);
        TestMemory.importMemoryFixture("mem-b", workspace, ProviderPlans.PERMITTED);
        PlanService.Created created = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
                new JsonProfileReader(), new JsonReportCodec()).create(request("mem-b", workspace, false));
        ExecutionContextBuilder.Build build = build(created.planId(), ProviderName.MOCK, null);

        WorkItemDeriver.Derived derived = WorkItemDeriver.derive(build.content());
        assertThat(derived.items()).extracting(i -> i.kind()).contains(WorkItemKind.APPLY,
                WorkItemKind.DISPATCH);
        assertThat(derived.accounting().scheduledPlanItems()).isEqualTo(build.content().planItems().size());
        assertThat(derived.accounting().reconciles()).isTrue();
        assertCoveredExactlyOnce(build.content(), derived);
        List<Integer> leading = derived.memberships().stream()
                .map(m -> m.planPositions().stream().mapToInt(Integer::intValue).min().orElseThrow()).toList();
        assertThat(leading).isSorted().doesNotHaveDuplicates();
        long runId = stage(build);
        String actual = String.join("\n", TestImports.rows(workspace, "SELECT position || '|' || kind || '|'"
                + " || target_id || '|' || state FROM work_item WHERE run_id = " + runId + " ORDER BY position"));
        String expected = String.join("\n", derived.items().stream().map(i -> i.position() + "|" + i.kind() + "|"
                + i.targetId() + "|" + i.state()).toList());
        assertThat(actual).isEqualTo(expected);
    }

    private static void assertCoveredExactlyOnce(ExecutionContextContent content, WorkItemDeriver.Derived derived) {
        List<Integer> positions = new ArrayList<>();
        derived.memberships().forEach(m -> positions.addAll(m.planPositions()));
        assertThat(positions).hasSize(content.planItems().size()).doesNotHaveDuplicates();
        for (int i = 1; i <= content.planItems().size(); i++) {
            assertThat(positions).contains(i);
        }
        assertThat(derived.accounting().reconciles()).isTrue();
    }

    private long stage(ExecutionContextBuilder.Build build) {
        ExecutionContextContent content = build.content();
        Run run = new Run(content.planId(), content.planDigest(), content.provider(), build.settingsJson(),
                build.settingsFingerprint(), build.contractVersion(), 4, 3, "retry-v1", content.memoryRevision(),
                content.glossaryVersion(), build.profileDigest(), RunState.ACTIVE);
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            long runId = runs.stage(run, build.context());
            runs.writeWorkItems(runId, WorkItemDeriver.derive(content).items());
            runs.publish(runId);
            return runId;
        }
    }

    private ExecutionContextBuilder.Build build(long planId, ProviderName provider,
            ProviderSettingsFile settings) {
        RecordingCredentials credentials = new RecordingCredentials();
        ProviderFactory factory = (name, file) -> switch (name) {
            case MOCK -> new MockProvider(file.dispatch());
            case DEEPL -> new DeepLProvider(file.deepl(), file.dispatch(), new OfficialDestinations(), credentials,
                    TestImports.CLOCK);
            case OPENAI -> throw new AssertionError("unused provider");
        };
        ExecutionContextBuilder builder = new ExecutionContextBuilder(factory, new JsonProfileReader(),
                new JsonProviderSettingsReader(), new JsonExecutionContextCodec());
        try (ProviderQueries queries = TestMemory.STORAGE.openProviderForRead(workspace)) {
            return builder.build(queries, new ExecutionContextBuilder.Request(planId, provider, settings));
        }
    }

    private static PlanRequest request(String dataset, Path workspace, boolean memoryOnly) {
        return new PlanRequest(dataset, null, new PlanRequest.Filters(false, List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of()), null, memoryOnly, null, null,
                null, null, null, null, workspace);
    }
}
