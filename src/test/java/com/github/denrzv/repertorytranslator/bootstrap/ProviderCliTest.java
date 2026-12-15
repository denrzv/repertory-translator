package com.github.denrzv.repertorytranslator.bootstrap;

import static com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.Run;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Task 8.3: the {@code provider} group through {@link Main#execute}. */
class ProviderCliTest {

    private static final String PROVIDER = "provider";
    private static final String LIST = "list";
    private static final String PREVIEW = "preview";
    private static final String PLAN = "--plan";
    private static final String PROVIDER_OPTION = "--provider";
    private static final String SETTINGS = "--settings";
    private static final String WORKSPACE = "--workspace";
    private static final String JSON = "--json";
    private static final String JSONL = "--jsonl";
    private static final String DEEPL = "deepl";
    private static final String OPENAI = "openai";
    private static final String MOCK = "mock";
    private static final Path EXAMPLE = Path.of("examples/provider-settings.example.json");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @TempDir
    Path dir;

    private Path ws;

    @BeforeEach
    void setUp() {
        ws = dir.resolve("ws");
    }

    private Run preview(long plan, String provider, Object... extra) {
        List<Object> args = new ArrayList<>(List.of(PROVIDER, PREVIEW, PLAN, plan, PROVIDER_OPTION, provider,
                WORKSPACE, ws));
        args.addAll(Arrays.asList(extra));
        return run(args.toArray());
    }

    private static JsonNode json(Run run) {
        assertThat(run.exit()).as(run.err()).isZero();
        return MAPPER.readTree(run.out());
    }

    private long permittedPlan() {
        ProviderPlans.importTree(ws, ProviderPlans.PERMITTED);
        return ProviderPlans.create(ProviderPlans.DATASET, ws, ProviderPlans.EXAMPLE_PROFILE).planId();
    }

    @Test
    void groupHelpListsSubcommandsAndCreatesNothing() throws IOException {
        assertThat(run("--help").out()).contains(PROVIDER);
        Run help = run(PROVIDER, "--help");
        assertThat(help.exit()).isZero();
        assertThat(help.out()).contains(LIST, PREVIEW);
        Run previewHelp = run(PROVIDER, PREVIEW, "--help");
        assertThat(previewHelp.exit()).isZero();
        assertThat(previewHelp.out()).startsWith("Usage:");
        Run group = run(PROVIDER);
        assertThat(group.exit()).isEqualTo(2);
        assertThat(group.out()).isEmpty();
        assertThat(group.err()).contains("Usage:");
        try (var files = Files.list(dir)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void providersListedOfflineWithFingerprints() {
        Run text = run(PROVIDER, LIST, SETTINGS, EXAMPLE);
        assertThat(text.exit()).as(text.err()).isZero();
        assertThat(text.out()).contains(MOCK, DEEPL, OPENAI, "mock-v1", "deepl-translate-v1", "openai-responses-v1",
                "2026-12-13", "settings fingerprint");

        JsonNode providers = json(run(PROVIDER, LIST, SETTINGS, EXAMPLE, JSON)).get("providers");
        assertThat(providers.valueStream().map(p -> p.get("name").stringValue())).containsExactly(MOCK, DEEPL,
                OPENAI);
        assertThat(providers).allSatisfy(p -> {
            assertThat(p.get("settingsFingerprint").stringValue()).hasSize(64);
            assertThat(p.get("verifiedOn").stringValue()).isEqualTo("2026-12-13");
        });
        assertThat(json(run(PROVIDER, LIST, JSON)).get("providers"))
                .allSatisfy(p -> assertThat(p.get("settingsFingerprint").isNull()).isTrue());
    }

    @Test
    void deeplFlatPathContextRuleListedOnlyWhenEnabled() throws IOException {
        Path flat = Files.writeString(dir.resolve("flat-settings.json"),
                "{\"format\":\"repertory-provider-settings\",\"formatVersion\":1,\"deepl\":{"
                        + "\"plan\":\"PRO\",\"modelType\":\"quality_optimized\",\"flatPathContext\":true}}");

        JsonNode enabled = json(run(PROVIDER, LIST, SETTINGS, flat, JSON)).get("providers").get(1);
        JsonNode disabled = json(run(PROVIDER, LIST, SETTINGS, EXAMPLE, JSON)).get("providers").get(1);

        assertThat(enabled.get("ruleVersions").toString()).contains("deepl-flat-context-v1");
        assertThat(disabled.get("ruleVersions").toString()).doesNotContain("deepl-flat-context-v1");
    }

    @Test
    void providerListStatesRetention() {
        JsonNode openAi = json(run(PROVIDER, LIST, JSON)).get("providers").get(2);

        JsonNode retention = openAi.get("retention");
        assertThat(retention.get("applicationState").stringValue()).isEqualTo("DISABLED");
        assertThat(retention.get("abuseMonitoringDays").intValue()).isEqualTo(30);
        assertThat(retention.get("zeroDataRetention").stringValue()).isEqualTo("NOT_ASSUMED");
        assertThat(retention.get("statement").stringValue()).contains("abuse-monitoring", "Zero Data Retention")
                .doesNotContainIgnoringCase("keeps no copy.");
    }

    @Test
    void previewOfAnUnpermittedPlan() {
        ProviderPlans.importTree(ws);
        long plan = ProviderPlans.create(ProviderPlans.DATASET, ws, ProviderPlans.EXAMPLE_PROFILE).planId();

        JsonNode report = json(preview(plan, DEEPL, SETTINGS, EXAMPLE, JSON));

        assertThat(report.get("eligibleRequests").intValue()).isZero();
        assertThat(report.get("externalProcessing").stringValue()).isEqualTo("UNKNOWN");
        assertThat(report.get("notBuilt")).isNotEmpty().allSatisfy(n -> assertThat(n.get("reason").stringValue())
                .isEqualTo("EXTERNAL_PROCESSING_NOT_PERMITTED"));
        assertThat(report.has("estimatedRequests")).isFalse();
        assertThat(report.toString()).doesNotContain("translationRequests");
    }

    @Test
    void payloadHiddenByDefaultAndShownOnRequest() {
        long plan = permittedPlan();

        Run hidden = preview(plan, OPENAI, SETTINGS, EXAMPLE);
        assertThat(hidden.exit()).as(hidden.err()).isZero();
        assertThat(hidden.out()).contains("Requests: ", " bytes").doesNotContain("anxiety", "waking", "Mind",
                "Sleep");

        Run shown = preview(plan, OPENAI, SETTINGS, EXAMPLE, "--show-payload");
        assertThat(shown.out()).contains("anxiety");
    }

    @Test
    void unknownPlanOrProviderAndUsageErrors() {
        long plan = permittedPlan();
        Run missing = preview(99, DEEPL, SETTINGS, EXAMPLE);
        assertThat(missing.exit()).isEqualTo(2);
        assertThat(missing.err()).contains("unknown plan 99");
        Run other = preview(plan, "other");
        assertThat(other.exit()).isEqualTo(2);
        assertThat(other.err()).contains("unknown provider other");
        Run both = preview(plan, MOCK, JSON, JSONL);
        assertThat(both.exit()).isEqualTo(2);
        assertThat(both.out()).isEmpty();
        Run noSettings = preview(plan, DEEPL);
        assertThat(noSettings.exit()).isEqualTo(2);
        assertThat(noSettings.err()).contains("--settings");
    }

    @Test
    void invalidSettingsExitThreeWithoutEchoingValues() throws IOException {
        long plan = permittedPlan();
        Path baseUrl = Files.writeString(dir.resolve("base-url.json"), "{\"format\":\"repertory-provider-settings\","
                + "\"formatVersion\":1,\"openai\":{\"model\":\"m\",\"maxOutputTokens\":20,"
                + "\"baseUrl\":\"https://sentinel-host.example\"}}");
        Path key = Files.writeString(dir.resolve("key.json"), "{\"format\":\"repertory-provider-settings\","
                + "\"formatVersion\":1,\"deepl\":{\"plan\":\"PRO\",\"apiKey\":\"sentinel-key-value\"}}");

        Run url = preview(plan, OPENAI, SETTINGS, baseUrl);
        assertThat(url.exit()).isEqualTo(3);
        assertThat(url.err()).contains("unknown field baseUrl").doesNotContain("sentinel");
        Run credential = run(PROVIDER, LIST, SETTINGS, key);
        assertThat(credential.exit()).isEqualTo(3);
        assertThat(credential.out()).isEmpty();
        assertThat(credential.err()).contains("credentials are read only from the environment variables")
                .doesNotContain("sentinel");
    }

    @Test
    void deeplPreviewOfSiblingsWithHints() {
        TestMemory.importMemoryFixture("mem-a", ws, ProviderPlans.PERMITTED, "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", ws);
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "preview-siblings",
                Path.of("src/test/resources/providers/preview-siblings.jsonl"), ws, null, null,
                List.of(ProviderPlans.PERMITTED)));
        long plan = ProviderPlans.create("preview-siblings", ws, null).planId();

        JsonNode requests = json(preview(plan, DEEPL, SETTINGS, EXAMPLE, JSON)).get("requests");

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).get("texts").intValue()).isEqualTo(3);
        JsonNode gaps = requests.get(0).get("gaps");
        assertThat(gaps).hasSize(1);
        assertThat(gaps.get(0).get("gap").stringValue()).isEqualTo("HINTS_NOT_SUPPORTED");
        assertThat(gaps.get(0).get("count").intValue()).isEqualTo(1);
    }

    @Test
    void priceRoleForAnotherProvider() {
        long plan = permittedPlan();

        JsonNode requests = json(preview(plan, DEEPL, SETTINGS, EXAMPLE, JSON)).get("requests");

        assertThat(requests).isNotEmpty().allSatisfy(r -> {
            assertThat(r.has("reservationEstimate")).isFalse();
            assertThat(r.get("costRefusals").get(0).get("reason").stringValue()).isEqualTo("PRICE_PROFILE_MISMATCH");
            assertThat(r.get("costRefusals").get(0).get("detail").stringValue()).contains("provider");
        });
    }

    @Test
    void jsonlPreview() {
        long plan = permittedPlan();

        Run run = preview(plan, MOCK, JSONL);

        assertThat(run.exit()).as(run.err()).isZero();
        List<String> lines = run.out().lines().toList();
        assertThat(lines).isNotEmpty().allSatisfy(line -> {
            JsonNode node = MAPPER.readTree(line);
            assertThat(node.isObject()).isTrue();
            assertThat(node.get("requestId").stringValue()).hasSize(32);
        });
    }
}
