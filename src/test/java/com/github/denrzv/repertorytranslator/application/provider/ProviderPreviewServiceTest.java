package com.github.denrzv.repertorytranslator.application.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.deepl.DeepLProvider;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.openai.OpenAiProvider;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Task 8.2: provider previews over synthetic plans, read-only and without sending. */
class ProviderPreviewServiceTest {

    static final ProviderSettingsFile SETTINGS = new ProviderSettingsFile(DispatchSettings.DEFAULT, null,
            new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", 50, 131_072, true, 3, 10, 30, 60,
                    1_048_576),
            new OpenAiSettings("example-model", 2000, 50, 200_000, 50L, null, null, null, 10, 120, 180, 1_048_576));
    private static final String SIBLINGS = "preview-siblings";

    @TempDir
    Path workspace;
    @TempDir
    Path files;

    private final RecordingCredentials credentials = new RecordingCredentials();

    /** Real adapters whose send is never reached; a credential read is recorded. */
    private final ProviderFactory factory = (name, settings) -> switch (name) {
        case MOCK -> new MockProvider(settings.dispatch());
        case DEEPL -> new DeepLProvider(settings.deepl(), settings.dispatch(), new OfficialDestinations(),
                credentials, Clock.systemUTC());
        case OPENAI -> new OpenAiProvider(settings.openai(), settings.dispatch(), new OfficialDestinations(),
                credentials, Clock.systemUTC());
    };

    private final ProviderPreviewService service = new ProviderPreviewService(TestMemory.STORAGE,
            new PlanContextLoader(new JsonProfileReader()), factory);

    private ProviderPreview preview(long planId, ProviderName provider, boolean payload) {
        return service.preview(new ProviderPreviewService.Request(planId, provider,
                provider == ProviderName.MOCK ? null : SETTINGS, payload, workspace));
    }

    @Test
    void previewOfAnUnpermittedPlan() {
        ProviderPlans.importTree(workspace);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace,
                ProviderPlans.EXAMPLE_PROFILE);

        ProviderPreview preview = preview(plan.planId(), ProviderName.DEEPL, false);

        assertThat(preview.externalProcessing()).isEqualTo(RightsDecision.UNKNOWN);
        assertThat(preview.eligibleRequests()).isZero();
        assertThat(preview.requests()).isEmpty();
        assertThat(preview.notBuilt()).isNotEmpty().allSatisfy(n -> assertThat(n.reason())
                .isEqualTo(RefusalReason.EXTERNAL_PROCESSING_NOT_PERMITTED.name()));
        assertThat(preview.planProblems()).extracting(Refusal::reason)
                .containsExactly(RefusalReason.EXTERNAL_PROCESSING_NOT_PERMITTED);
        assertThat(credentials.reads()).isZero();
    }

    @Test
    void priceRoleForAnotherProvider() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace,
                ProviderPlans.EXAMPLE_PROFILE);

        ProviderPreview preview = preview(plan.planId(), ProviderName.DEEPL, false);

        assertThat(preview.eligibleRequests()).isEqualTo(preview.requests().size()).isPositive();
        assertThat(preview.requests()).allSatisfy(r -> {
            assertThat(r.estimate()).isNull();
            assertThat(r.costRefusals()).anySatisfy(c -> {
                assertThat(c.reason()).isEqualTo(RefusalReason.PRICE_PROFILE_MISMATCH);
                assertThat(c.detail()).contains("provider");
            });
            assertThat(r.payload()).isNull();
        });
    }

    @Test
    void matchingPriceRoleGivesEstimates() throws IOException {
        Path profile = files.resolve("deepl-profile.json");
        Files.writeString(profile, Files.readString(ProviderPlans.EXAMPLE_PROFILE)
                .replace("\"example-mt\"", "\"deepl\"").replace("\"example-mt-model\"", "\"quality_optimized\""));
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, profile);

        ProviderPreview preview = preview(plan.planId(), ProviderName.DEEPL, false);

        assertThat(preview.requests()).isNotEmpty().allSatisfy(r -> {
            assertThat(r.costRefusals()).isEmpty();
            assertThat(r.estimate().amount().currency()).isEqualTo("EUR");
            assertThat(r.estimate().assumptions()).contains(ReservationEstimate.DEEPL_CHARACTERS);
        });
    }

    @Test
    void previewOfARequestWithGlossaryEntries() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.approve(workspace, "stitching pain", "колющая боль");
        ProviderPlans.approve(workspace, "night", "ночью");
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);

        ProviderPreview preview = preview(plan.planId(), ProviderName.DEEPL, false);

        List<ProviderPreview.Glossary> glossaries = preview.requests().stream().map(ProviderPreview.Request::glossary)
                .filter(g -> g != null && g.entries() == 2).toList();
        assertThat(glossaries).hasSize(1).first().satisfies(g -> {
            assertThat(g.status()).isEqualTo(ProviderPreview.UNRESOLVED);
            assertThat(g.contentDigest()).hasSize(64);
            assertThat(g.derivedName()).startsWith("repertory-");
        });
        assertThat(credentials.reads()).as("no credential read, so no connection").isZero();
    }

    @Test
    void previewSizesIncludeTheGlossaryIdAllowance() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.approve(workspace, "stitching pain", "колющая боль");
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);

        ProviderPreview preview = preview(plan.planId(), ProviderName.DEEPL, true);

        assertThat(preview.requests()).filteredOn(r -> r.glossary() != null).isNotEmpty().allSatisfy(r -> {
            assertThat(r.payload()).doesNotContain("glossary_id");
            assertThat(r.bytes()).isEqualTo(r.payload().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                    + DeepLProvider.GLOSSARY_ID_ALLOWANCE);
        });
        assertThat(preview.requests()).filteredOn(r -> r.glossary() == null).isNotEmpty().allSatisfy(r ->
                assertThat(r.bytes()).isEqualTo(r.payload().getBytes(java.nio.charset.StandardCharsets.UTF_8)
                        .length));
    }

    @Test
    void deeplPreviewOfSiblingsWithHints() {
        TestMemory.importMemoryFixture("mem-a", workspace, ProviderPlans.PERMITTED, "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", workspace);
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", SIBLINGS,
                Path.of("src/test/resources/providers/" + SIBLINGS + ".jsonl"), workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        ProviderPlans.Stored plan = ProviderPlans.create(SIBLINGS, workspace, null);

        ProviderPreview deepl = preview(plan.planId(), ProviderName.DEEPL, false);
        ProviderPreview openAi = preview(plan.planId(), ProviderName.OPENAI, true);

        assertThat(deepl.requests()).singleElement().satisfies(r -> {
            assertThat(r.texts()).isEqualTo(3);
            assertThat(r.gaps()).singleElement().satisfies(g -> {
                assertThat(g.gap()).isEqualTo(RequestItem.HINTS_NOT_SUPPORTED);
                assertThat(g.count()).isEqualTo(1);
            });
        });
        assertThat(openAi.requests()).singleElement().satisfies(r -> {
            assertThat(r.gaps()).isEmpty();
            assertThat(r.payload()).contains("беспокойный", "restless");
        });
    }

    @Test
    void deeplPreviewGroupsFlatPathsByChapterWhenFlatPathContextEnabled() throws IOException {
        Path input = files.resolve("flat-chapters.jsonl");
        Files.writeString(input, String.join("\n", flatRow("r1", "Sleep, deep"),
                flatRow("r2", "Sleep, chill, during"), flatRow("r3", "Vertigo, morning")) + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "flat-chapters", input, workspace,
                null, null, List.of(ProviderPlans.PERMITTED)));
        ProviderPlans.Stored plan = ProviderPlans.create("flat-chapters", workspace, null);
        ProviderSettingsFile flatSettings = new ProviderSettingsFile(DispatchSettings.DEFAULT, null,
                new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", 50, 131_072, true, 3, 10, 30, 60,
                        1_048_576, true), null);

        ProviderPreview preview = service.preview(new ProviderPreviewService.Request(plan.planId(),
                ProviderName.DEEPL, flatSettings, true, workspace));

        assertThat(preview.requests()).hasSize(2);
        assertThat(preview.requests().get(0).texts()).isEqualTo(2);
        assertThat(preview.requests().get(0).payload())
                .contains("Homeopathic repertory of symptoms, chapter \\\"Sleep\\\"."
                        + " The entries are rubric headings listing a symptom and its details.");
        assertThat(preview.requests().get(1).texts()).isEqualTo(1);
        assertThat(preview.requests().get(1).payload())
                .contains("Homeopathic repertory of symptoms, chapter \\\"Vertigo\\\"."
                        + " The entries are rubric headings listing a symptom and its details.");
        assertThat(credentials.reads()).isZero();
    }

    @Test
    void deeplPreviewGroupsFlatSegmentSiblingsByParentPath() throws IOException {
        String dataset = "flat-segments";
        Path input = files.resolve("flat-segments.jsonl");
        Files.writeString(input, String.join("\n",
                flatSegmentRow(dataset, "r1", "Sleep"),
                flatSegmentRow(dataset, "r2", "Sleep, deep"),
                flatSegmentRow(dataset, "r3", "Sleep, deep, menses, during"),
                flatSegmentRow(dataset, "r4", "Sleep, deep, dinner, after")) + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", dataset, input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        PlanService.Created created = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
                new JsonProfileReader(), new JsonReportCodec()).create(new PlanRequest(dataset, null,
                        PlanRequest.Filters.none(false), null, false, null, null, null, null, null, null, workspace,
                        "segments"));
        ProviderSettingsFile flatSettings = new ProviderSettingsFile(DispatchSettings.DEFAULT, null,
                new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", 50, 131_072, true, 3, 10, 30, 60,
                        1_048_576, true), null);
        JsonMapper mapper = JsonMapper.builder().build();

        ProviderPreview preview = service.preview(new ProviderPreviewService.Request(created.planId(),
                ProviderName.DEEPL, flatSettings, true, workspace));

        Map<String, List<String>> textsByContext = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (ProviderPreview.Request request : preview.requests()) {
            JsonNode payload = mapper.readTree(request.payload());
            String context = payload.has("context") ? payload.get("context").stringValue() : "";
            assertThat(seen.add(context)).as("one request per distinct parent path").isTrue();
            textsByContext.put(context, payload.get("text").valueStream().map(JsonNode::stringValue).toList());
        }
        assertThat(textsByContext).containsOnlyKeys("", "Sleep", "Sleep, deep");
        assertThat(textsByContext.get("")).containsExactly("Sleep");
        assertThat(textsByContext.get("Sleep")).containsExactly("deep");
        assertThat(textsByContext.get("Sleep, deep")).containsExactlyInAnyOrder("menses, during",
                "dinner, after");
        assertThat(preview.requests()).allSatisfy(r -> assertThat(r.payload())
                .doesNotContain("Homeopathic repertory"));
        assertThat(credentials.reads()).isZero();
    }

    private static String flatSegmentRow(String dataset, String key, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + key
                + "\", \"structure\": \"FLAT_PATH\", \"sourceLanguage\": \"en\", \"sourceText\": \"" + text + "\"}";
    }

    private static String flatRow(String key, String text) {
        return flatSegmentRow("flat-chapters", key, text);
    }

    @Test
    void mockNeedsNoSettingsOthersDoAndUnknownPlan() {
        ProviderPlans.importTree(workspace, ProviderPlans.PERMITTED);
        ProviderPlans.Stored plan = ProviderPlans.create(ProviderPlans.DATASET, workspace, null);

        ProviderPreview mock = preview(plan.planId(), ProviderName.MOCK, false);
        assertThat(mock.requests()).isNotEmpty().allSatisfy(r -> {
            assertThat(r.estimate()).isNull();
            assertThat(r.costRefusals()).isEmpty();
        });
        assertThatThrownBy(() -> service.preview(new ProviderPreviewService.Request(plan.planId(),
                ProviderName.OPENAI, null, false, workspace))).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("--settings");
        assertThatThrownBy(() -> preview(99, ProviderName.MOCK, false)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("unknown plan 99");
    }
}
