package com.github.denrzv.repertorytranslator.application.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.deepl.DeepLProvider;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.openai.OpenAiProvider;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.planning.ProfileReader;
import com.github.denrzv.repertorytranslator.application.provider.FakeProvider;
import com.github.denrzv.repertorytranslator.application.provider.DispatchPlan;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.ProviderQueries;
import com.github.denrzv.repertorytranslator.application.provider.ProviderSettingsReader;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;
import com.github.denrzv.repertorytranslator.domain.execution.Run;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.MockSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.domain.provider.SettingsFingerprint;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Task 3.1: one immutable, deterministic, content-verified execution context. */
class ExecutionContextBuilderTest {

    private static final DeepLSettings DEEPL = new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", 50,
            131_072, true, 3, 10, 30, 60, 1_048_576);
    private static final OpenAiSettings OPENAI = new OpenAiSettings("example-model", 2000, 50, 200_000, 50L,
            "low", new BigDecimal("0.20"), null, 10, 120, 180, 1_048_576);
    private static final ProviderSettingsFile SETTINGS = new ProviderSettingsFile(DispatchSettings.DEFAULT,
            new MockSettings(), DEEPL, OPENAI);
    private static final Path PROFILE = Path.of("src/test/resources/planning/profile-full.json");

    @TempDir
    Path workspace;

    @TempDir
    Path data;

    private final RecordingCredentials credentials = new RecordingCredentials();
    private final ProviderFactory factory = (name, settings) -> switch (name) {
        case MOCK -> new MockProvider(settings.dispatch());
        case DEEPL -> new DeepLProvider(settings.deepl(), settings.dispatch(), new OfficialDestinations(),
                credentials, TestImports.CLOCK);
        case OPENAI -> new OpenAiProvider(settings.openai(), settings.dispatch(), new OfficialDestinations(),
                credentials, TestImports.CLOCK);
    };
    private final ProfileReader profiles = new JsonProfileReader();
    private final ProviderSettingsReader settingsReader = new JsonProviderSettingsReader();
    private final ExecutionContextCodec codec = new JsonExecutionContextCodec();
    private final ExecutionContextBuilder builder = new ExecutionContextBuilder(factory, profiles, settingsReader,
            codec);
    private final ExecutionContextVerifier verifier = new ExecutionContextVerifier(codec, settingsReader, profiles,
            factory);

    private ExecutionContextBuilder.Build build(long planId, ProviderName provider, ProviderSettingsFile settings) {
        try (ProviderQueries queries = TestMemory.STORAGE.openProviderForRead(workspace)) {
            return builder.build(queries, new ExecutionContextBuilder.Request(planId, provider, settings));
        }
    }

    private ExecutionContextBuilder.Build build(long planId, ProviderSettingsFile settings) {
        return build(planId, ProviderName.DEEPL, settings);
    }

    private long stageAndPublish(ExecutionContextBuilder.Build build) {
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

    private void verifyStored(long runId) {
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace);
                ProviderQueries queries = TestMemory.STORAGE.openProviderForRead(workspace)) {
            RunRepository.StoredRun stored = runs.load(runId).orElseThrow();
            verifier.verify(stored.run(), stored.context(),
                    queries.dispatchPlan(stored.run().planId()).orElseThrow());
        }
    }

    @Test
    void buildsIdenticallyTwiceWithDeterministicRequestIdsAndDigests() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);

        ExecutionContextBuilder.Build first = build(plan.planId(), SETTINGS);
        ExecutionContextBuilder.Build second = build(plan.planId(), SETTINGS);

        assertThat(second.context()).isEqualTo(first.context());
        assertThat(second.context().contextJson()).isEqualTo(first.context().contextJson());
        assertThat(second.content()).isEqualTo(first.content());
        assertThat(second.settingsJson()).isEqualTo(first.settingsJson());
        assertThat(second.settingsFingerprint()).isEqualTo(first.settingsFingerprint());
        ExecutionContextContent content = first.content();
        assertThat(content.requests()).isNotEmpty();
        for (int i = 0; i < content.requests().size(); i++) {
            ProviderRequest request = content.requests().get(i);
            assertThat(request.ordinal()).isEqualTo(i + 1);
            assertThat(request.requestId()).isEqualTo(ProviderRequest.id(content.planDigest(), ProviderName.DEEPL,
                    content.settingsFingerprint(), i + 1));
        }
        assertThat(content.requestIds()).doesNotHaveDuplicates();
        assertThat(codec.decode(first.context().contextJson())).isEqualTo(content);
        assertThat(WorkItemDeriver.derive(second.content())).isEqualTo(WorkItemDeriver.derive(content));
        assertThat(credentials.reads()).isZero();
    }

    @Test
    void persistsCompleteCanonicalSettingsWithoutCredentialsAndRedactsText() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.approve(workspace, "stitching pain", "колющая боль");
        ProviderPlans.approve(workspace, "night", "ночью");
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);

        ExecutionContextBuilder.Build build = build(plan.planId(), SETTINGS);
        ProviderSettingsFile parsed = settingsReader.parse(build.settingsJson());

        assertThat(parsed).isEqualTo(SETTINGS);
        assertThat(build.settingsJson()).contains("\"deepl\"", "\"openai\"", "\"permitTtlSeconds\":60",
                "\"maxTextsPerRequest\":50", "\"glossaries\":true", "\"maxGlossaryCandidates\":3",
                "\"maxOutputTokens\":2000", "\"reasoningEffort\":\"low\"", "\"temperature\":\"0.20\"");
        assertThat(build.settingsJson()).doesNotContain("apiKey", "api_key", "authorization", "password");
        assertThat(build.content().settingsContentDigest())
                .isEqualTo(com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext
                        .sha256(build.settingsJson()));
        assertThat(build.settingsFingerprint()).isEqualTo(SettingsFingerprint.of(
                build.content().contract(), parsed.deepl(), parsed.dispatch()));
        assertThat(build.content().effectiveInputs())
                .anySatisfy(input -> assertThat(input.glossary()).isNotEmpty());
        assertThat(build.content().requests())
                .anySatisfy(request -> assertThat(request.glossarySet()).isNotNull());
        assertThat(build.context().toString()).doesNotContain("stitching", "колющая", "Mind", "anxiety")
                .contains("contextDigest");
        assertThat(build.content().toString()).doesNotContain("stitching", "колющая", "Mind", "anxiety")
                .contains("<redacted>");
        assertThat(WorkItemDeriver.derive(build.content()).toString())
                .doesNotContain("stitching", "колющая", "Mind", "anxiety");
        assertThat(credentials.reads()).isZero();

        long runId = stageAndPublish(build);
        verifyStored(runId);
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            RunRepository.StoredRun stored = runs.load(runId).orElseThrow();
            assertThat(stored.run().settingsJson()).isEqualTo(build.settingsJson()).doesNotContain("apiKey",
                    "api_key", "authorization", "password");
            assertThat(stored.context().contextDigest()).isEqualTo(build.context().contextDigest());
        }
    }

    @Test
    void persistedContextStaysFrozenAfterGlossaryRetirement() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.approve(workspace, "stitching pain", "колющая боль");
        var night = ProviderPlans.approve(workspace, "night", "ночью");
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);
        ExecutionContextBuilder.Build build = build(plan.planId(), SETTINGS);
        long runId = stageAndPublish(build);

        ProviderPlans.retire(workspace, night.entryId());
        verifyStored(runId);

        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            RunRepository.StoredRun stored = runs.load(runId).orElseThrow();
            assertThat(stored.context()).isEqualTo(build.context());
            ExecutionContextContent content = codec.decode(stored.context().contextJson());
            assertThat(content.effectiveInputs()).anySatisfy(input -> {
                assertThat(input.glossary()).anySatisfy(term -> assertThat(term.targetTerm())
                        .isEqualTo("ночью"));
            });
        }
        var current = ProviderPlans.context(workspace, plan.planId());
        assertThat(current.items()).anySatisfy(item -> assertThat(item.glossary())
                .anySatisfy(refusal -> assertThat(refusal.reason().name()).isEqualTo(
                        "GLOSSARY_ENTRY_NOT_APPROVED")));
    }

    @Test
    void preservesAllSourceRowMappingsWhenARequestDeduplicatesRows() throws IOException {
        Path input = data.resolve("dups.jsonl");
        Files.writeString(input, String.join("\n",
                row("dups", "x1", "1", "Sleep"), row("dups", "x2", "2", "Sleep")) + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "dups", input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        PlanService.Created created = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, profiles,
                new JsonReportCodec()).create(request("dups", workspace));
        ExecutionContextBuilder.Build build = build(created.planId(), ProviderName.MOCK, null);

        assertThat(build.content().planItems()).hasSize(2);
        assertThat(build.content().planItems().get(0).effectiveInputId())
                .isEqualTo(build.content().planItems().get(1).effectiveInputId());
        assertThat(build.content().requests()).singleElement().satisfies(request -> {
            assertThat(request.items()).singleElement().satisfies(item ->
                    assertThat(item.planPositions()).containsExactly(1, 2));
            assertThat(build.content().sourceRowsForRequest(request.requestId()))
                    .containsEntry(1, "x1").containsEntry(2, "x2").hasSize(2);
        });
        WorkItemDeriver.Derived derived = WorkItemDeriver.derive(build.content());
        assertThat(derived.items()).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(WorkItemKind.DISPATCH);
            assertThat(item.targetId()).isEqualTo(build.content().requests().getFirst().requestId());
        });
        assertThat(derived.memberships().getFirst().planPositions()).containsExactly(1, 2);
        assertThat(derived.accounting().scheduled(WorkItemKind.DISPATCH)).isEqualTo(2);
        assertThat(derived.accounting().workItemCount()).isEqualTo(1);
    }

    @Test
    void verifiesPersistedSettingsPricingContentAndPlanBindingIntegrity() throws Exception {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, PROFILE);
        ExecutionContextBuilder.Build build = build(plan.planId(), SETTINGS);
        String profileFileDigest = profiles.read(PROFILE).sha256();
        String canonicalDigest = profiles.parse(ProviderPlans.context(workspace, plan.planId()).plan().profileJson())
                .sha256();
        assertThat(build.content().profileFileDigest()).isEqualTo(profileFileDigest);
        assertThat(build.content().profileContentDigest()).isEqualTo(canonicalDigest);
        assertThat(build.profileDigest()).isEqualTo(profileFileDigest);
        assertThat(canonicalDigest).isNotEqualTo(profileFileDigest);
        long runId = stageAndPublish(build);
        verifyStored(runId);

        String tampered = build.settingsJson().replace("\"permitTtlSeconds\":60", "\"permitTtlSeconds\":61");
        assertThat(tampered).isNotEqualTo(build.settingsJson());
        TestImports.execute(workspace, "UPDATE translation_run SET settings_json = '" + tampered
                + "' WHERE run_id = " + runId);
        assertThatThrownBy(() -> verifyStored(runId)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("settings content digest");

        TestImports.execute(workspace, "UPDATE translation_run SET settings_json = '" + build.settingsJson()
                + "' WHERE run_id = " + runId);
        String profileJson = ProviderPlans.context(workspace, plan.planId()).plan().profileJson();
        String changedProfile = profileJson.replace("\"20.00\"", "\"21.00\"");
        assertThat(changedProfile).isNotEqualTo(profileJson);
        TestImports.execute(workspace, "UPDATE translation_plan SET profile_json = '" + changedProfile
                + "' WHERE plan_id = " + plan.planId());
        assertThatThrownBy(() -> verifyStored(runId)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pricing profile content digest");

        TestImports.execute(workspace, "UPDATE translation_plan SET profile_json = '" + profileJson
                + "' WHERE plan_id = " + plan.planId());
        TestImports.execute(workspace, "UPDATE translation_run SET settings_fingerprint = '" + "b".repeat(64)
                + "' WHERE run_id = " + runId);
        assertThatThrownBy(() -> verifyStored(runId)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("settings fingerprint");
        TestImports.execute(workspace, "UPDATE translation_run SET settings_fingerprint = '"
                + build.settingsFingerprint() + "' WHERE run_id = " + runId);
        TestImports.execute(workspace, "UPDATE translation_run SET context_digest = '" + "b".repeat(64)
                + "' WHERE run_id = " + runId);
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            assertThatThrownBy(() -> runs.load(runId)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("SHA-256");
        }
    }

    @Test
    void verifiesPinnedSnapshotVersionsAndCurrentRuntimeContract() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, PROFILE);
        ExecutionContextBuilder.Build build = build(plan.planId(), SETTINGS);
        long runId = stageAndPublish(build);

        Run storedRun;
        com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext storedContext;
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace);
                ProviderQueries queries = TestMemory.STORAGE.openProviderForRead(workspace)) {
            RunRepository.StoredRun stored = runs.load(runId).orElseThrow();
            storedRun = stored.run();
            storedContext = stored.context();
            DispatchPlan original = queries.dispatchPlan(storedRun.planId()).orElseThrow();
            verifier.verify(storedRun, storedContext, original);

            DispatchPlan otherSnapshot = new DispatchPlan(original.planId(), original.planDigest(), "other@1",
                    original.datasetId(), original.sourceLanguage(), original.targetLanguage(), original.memoryOnly(),
                    original.memoryRevision(), original.glossaryVersion(), original.profileSha256(),
                    original.profileJson());
            assertThatThrownBy(() -> verifier.verify(storedRun, storedContext, otherSnapshot))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("snapshotRef");
            DispatchPlan flippedMemoryOnly = new DispatchPlan(original.planId(), original.planDigest(),
                    original.snapshotRef(), original.datasetId(), original.sourceLanguage(),
                    original.targetLanguage(), !original.memoryOnly(), original.memoryRevision(),
                    original.glossaryVersion(), original.profileSha256(), original.profileJson());
            assertThatThrownBy(() -> verifier.verify(storedRun, storedContext, flippedMemoryOnly))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("memoryOnly");
            DispatchPlan otherMemory = new DispatchPlan(original.planId(), original.planDigest(),
                    original.snapshotRef(), original.datasetId(), original.sourceLanguage(),
                    original.targetLanguage(), original.memoryOnly(), original.memoryRevision() + 1,
                    original.glossaryVersion(), original.profileSha256(), original.profileJson());
            assertThatThrownBy(() -> verifier.verify(storedRun, storedContext, otherMemory))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("memory revision");
            DispatchPlan otherGlossary = new DispatchPlan(original.planId(), original.planDigest(),
                    original.snapshotRef(), original.datasetId(), original.sourceLanguage(),
                    original.targetLanguage(), original.memoryOnly(), original.memoryRevision(),
                    original.glossaryVersion() + 1, original.profileSha256(), original.profileJson());
            assertThatThrownBy(() -> verifier.verify(storedRun, storedContext, otherGlossary))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("glossary version");

            Run wrongMemory = new Run(storedRun.planId(), storedRun.planDigest(), storedRun.provider(),
                    storedRun.settingsJson(), storedRun.settingsFingerprint(), storedRun.contractVersion(),
                    storedRun.concurrency(), storedRun.maxAttempts(), storedRun.retryPolicyIdentity(),
                    storedRun.memoryRevision() + 1, storedRun.glossaryVersion(), storedRun.profileDigest(),
                    storedRun.state());
            assertThatThrownBy(() -> verifier.verify(wrongMemory, storedContext, original))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("run memory revision");
            Run wrongGlossary = new Run(storedRun.planId(), storedRun.planDigest(), storedRun.provider(),
                    storedRun.settingsJson(), storedRun.settingsFingerprint(), storedRun.contractVersion(),
                    storedRun.concurrency(), storedRun.maxAttempts(), storedRun.retryPolicyIdentity(),
                    storedRun.memoryRevision(), storedRun.glossaryVersion() + 1, storedRun.profileDigest(),
                    storedRun.state());
            assertThatThrownBy(() -> verifier.verify(wrongGlossary, storedContext, original))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("run glossary version");

            ProviderFactory driftedFactory = (name, settings) -> {
                TranslationProvider real = factory.create(name, settings);
                ProviderContract contract = new ProviderContract(real.contract().provider(),
                        real.contract().contractVersion(), real.contract().verifiedOn(),
                        List.of("drifted-rule-v2"), real.contract().promptSha256());
                return new ContractDriftedProvider(real, contract);
            };
            ExecutionContextVerifier drifted = new ExecutionContextVerifier(codec, settingsReader, profiles,
                    driftedFactory);
            assertThatThrownBy(() -> drifted.verify(storedRun, storedContext, original))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("runtime")
                    .hasMessageContaining("contract");
        }
    }

    @Test
    void persistedContextContentMustMatchTheRunPlanBinding() throws Exception {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored first = ProviderPlans.create(ProviderPlans.DATASET, workspace, PROFILE);
        PlanService.Created second = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, profiles,
                new JsonReportCodec()).create(request("plan", workspace, List.of("d1")));
        assertThat(second.planId()).isNotEqualTo(first.planId());
        ExecutionContextBuilder.Build build = build(first.planId(), SETTINGS);
        long runId = stageWithRun(build, second.planId(), second.plan().digest());

        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace);
                ProviderQueries queries = TestMemory.STORAGE.openProviderForRead(workspace)) {
            RunRepository.StoredRun stored = runs.load(runId).orElseThrow();
            assertThatThrownBy(() -> verifier.verify(stored.run(), stored.context(),
                    queries.dispatchPlan(second.planId()).orElseThrow()))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("another plan");
        }
        TestImports.execute(workspace, "UPDATE translation_run SET plan_digest = '" + "b".repeat(64)
                + "' WHERE run_id = " + runId);
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            assertThatThrownBy(() -> runs.load(runId)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("not bound to its published plan");
        }
        TestImports.execute(workspace, "UPDATE translation_run SET plan_digest = '" + second.plan().digest()
                + "', context_json = '{\"requests\":[]}', context_digest = '" + "b".repeat(64)
                + "' WHERE run_id = " + runId);
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            assertThatThrownBy(() -> runs.load(runId)).hasMessageContaining("SHA-256");
        }
    }

    private long stageWithRun(ExecutionContextBuilder.Build build, long planId, String digest) {
        ExecutionContextContent content = build.content();
        Run run = new Run(planId, digest, content.provider(), build.settingsJson(), build.settingsFingerprint(),
                build.contractVersion(), 4, 3, "retry-v1", content.memoryRevision(), content.glossaryVersion(),
                build.profileDigest(), RunState.ACTIVE);
        com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext forged =
                new com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext(planId, digest,
                        build.context().contextJson(), build.context().contextDigest());
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            long runId = runs.stage(run, forged);
            runs.writeWorkItems(runId, WorkItemDeriver.derive(content).items());
            runs.publish(runId);
            return runId;
        }
    }

    @Test
    void codecRoundTripsAndRejectsUnknownFieldsWithoutEchoingContextText() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);
        ExecutionContextBuilder.Build build = build(plan.planId(), SETTINGS);
        String encoded = build.context().contextJson();

        assertThat(codec.decode(encoded)).isEqualTo(build.content());
        String tampered = encoded.replace("\"format\":\"execution-context-v1\"",
                "\"format\":\"execution-context-v1\",\"unexpected\":\"ignored\"");
        assertThatThrownBy(() -> codec.decode(tampered)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown field unexpected").hasMessageNotContaining("anxiety")
                .hasMessageNotContaining("stitching");
        assertThat(build.content().toString()).doesNotContain("anxiety", "stitching");
    }

    @Test
    void requestLookupIsBoundedAfterOneBuildAndDoesNotRebuild() throws IOException {
        int children = 120;
        Path input = data.resolve("large.jsonl");
        StringBuilder jsonl = new StringBuilder(row("large", "root", "1", null, "Root")).append("\n");
        for (int i = 1; i <= children; i++) {
            jsonl.append(row("large", "r" + i, Integer.toString(i + 1), "1", "label " + i)).append("\n");
        }
        Files.writeString(input, jsonl.toString());
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "large", input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        PlanService.Created created = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, profiles,
                new JsonReportCodec()).create(request("large", workspace));

        AtomicInteger measures = new AtomicInteger();
        ProviderFactory countingFactory = (name, settings) -> switch (name) {
            case MOCK -> new MockProvider(settings.dispatch());
            case DEEPL -> new CountingProvider(new FakeProvider(settings.deepl()), measures);
            case OPENAI -> new CountingProvider(new FakeProvider(settings.openai()), measures);
        };
        ExecutionContextBuilder counting = new ExecutionContextBuilder(countingFactory, profiles, settingsReader,
                codec);
        ExecutionContextBuilder.Build build;
        try (ProviderQueries queries = TestMemory.STORAGE.openProviderForRead(workspace)) {
            build = counting.build(queries, new ExecutionContextBuilder.Request(created.planId(), ProviderName.DEEPL,
                    SETTINGS));
        }
        int afterBuild = measures.get();

        assertThat(build.content().planItems()).hasSize(children + 1);
        assertThat(build.content().requests()).hasSizeGreaterThan(1);
        assertThat(afterBuild).isPositive();
        String requestId = build.content().requestIds().getFirst();
        WorkItemDeriver.Derived first = WorkItemDeriver.derive(build.content());
        for (int i = 0; i < 5_000; i++) {
            assertThat(build.content().request(requestId)).isPresent();
            assertThat(build.content().sourceRowsForRequest(requestId)).isNotEmpty();
            assertThat(build.content().requestIdForPlanPosition(1)).isPresent();
        }
        assertThat(WorkItemDeriver.derive(build.content())).isEqualTo(first);
        assertThat(measures.get()).as("no provider rebuild during per-request lookup").isEqualTo(afterBuild);
        assertThat(first.accounting().scheduledPlanItems()).isEqualTo(children + 1);
        assertThat(first.accounting().reconciles()).isTrue();
    }

    @Test
    void rejectsUnknownPlanAndStaleExpectedDigest() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);
        try (ProviderQueries queries = TestMemory.STORAGE.openProviderForRead(workspace)) {
            assertThatThrownBy(() -> builder.build(queries, new ExecutionContextBuilder.Request(999L,
                    ProviderName.MOCK, null))).isInstanceOf(
                    com.github.denrzv.repertorytranslator.application.importing.InvalidRequest.class)
                    .hasMessageContaining("unknown plan 999");
            assertThatThrownBy(() -> builder.build(queries, new ExecutionContextBuilder.Request(plan.planId(),
                    "b".repeat(64), ProviderName.MOCK, null))).isInstanceOf(
                    com.github.denrzv.repertorytranslator.application.importing.InvalidRequest.class)
                    .hasMessageContaining("digest");
        }
    }

    private static String row(String dataset, String key, String id, String text) {
        return row(dataset, key, id, null, text);
    }

    private static String row(String dataset, String key, String id, String parent, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\""
                + (parent == null ? "" : ", \"parentId\": \"" + parent + "\"")
                + ", \"chapterId\": 5, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"" + text + "\"}";
    }

    private static PlanRequest request(String dataset, Path workspace, List<String> rows) {
        return new PlanRequest(dataset, null, new PlanRequest.Filters(false, List.of(), List.of(), List.of(),
                rows, List.of(), List.of(), List.of(), List.of()), null, false, null, null, null, null, null, null,
                workspace);
    }

    private static PlanRequest request(String dataset, Path workspace) {
        return request(dataset, workspace, List.of());
    }

    /** Reports a changed runtime contract while delegating everything else. */
    private static final class ContractDriftedProvider implements TranslationProvider {

        private final TranslationProvider delegate;
        private final ProviderContract contract;

        ContractDriftedProvider(TranslationProvider delegate, ProviderContract contract) {
            this.delegate = delegate;
            this.contract = contract;
        }

        @Override
        public ProviderContract contract() {
            return contract;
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
            return delegate.send(prepared, permit);
        }
    }

    /** Counts provider measurements without changing any provider behaviour. */
    private static final class CountingProvider implements TranslationProvider {

        private final TranslationProvider delegate;
        private final AtomicInteger measures;

        CountingProvider(TranslationProvider delegate, AtomicInteger measures) {
            this.delegate = delegate;
            this.measures = measures;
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
            measures.incrementAndGet();
            return delegate.measure(request);
        }

        @Override
        public PreparedRequest prepare(ProviderRequest request, VerifiedGlossary glossary) {
            return delegate.prepare(request, glossary);
        }

        @Override
        public ProviderOutcome send(PreparedRequest prepared, ConsumedPermit permit) {
            return delegate.send(prepared, permit);
        }
    }
}
