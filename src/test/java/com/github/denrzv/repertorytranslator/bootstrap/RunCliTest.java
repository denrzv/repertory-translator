package com.github.denrzv.repertorytranslator.bootstrap;

import static com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.execution.RunOrchestrator;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.Run;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Group 8: minimal {@code run} CLI commands, export, status, reconcile and paid-start validation. */
class RunCliTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Path EXAMPLE_SETTINGS = Path.of("examples/provider-settings.example.json");
    private static final Path PROFILE = Path.of("src/test/resources/ledger/profile-deepl-100-eur.json");

    @TempDir
    Path dir;

    private Path ws;

    @BeforeEach
    void setUp() {
        ws = dir.resolve("ws");
    }

    private Run run(Object... args) {
        return CliCommandsTest.run(args);
    }

    private JsonNode json(Run run) {
        assertThat(run.exit()).as(run.err()).isZero();
        return MAPPER.readTree(run.out());
    }

    private void importSynthetic() {
        assertThat(run("import", "--adapter", "jsonl", "--dataset", "synthetic-en", "--input",
                "examples/rubrics.jsonl", "--workspace", ws, "--rights",
                "external-processing=permitted").exit()).isZero();
    }

    private long createPlan(String dataset) {
        assertThat(run("plan", "create", "--dataset", dataset, "--workspace", ws).exit()).isZero();
        return Long.parseLong(TestImports.rowsUnchecked(ws,
                "SELECT plan_id FROM translation_plan ORDER BY plan_id DESC LIMIT 1").getFirst());
    }

    @Test
    void runGroupHelpListsOnlyLiteCommandsAndCreatesNothing() throws IOException {
        assertThat(run("--help").out()).contains("run");
        Run help = run("run", "--help");
        assertThat(help.exit()).isZero();
        assertThat(help.out()).contains("start", "resume", "status", "reconcile", "export")
                .doesNotContain("rollback", "list");
        assertThat(run("run").exit()).isEqualTo(2);
        assertThat(run("run", "status", "--help").exit()).isZero();
        assertThat(run("run", "export", "--help").exit()).isZero();
        try (var files = Files.list(dir)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void mockEndToEndStartResumeStatusAndExportAreOfflineDeterministicAndReadOnly() throws IOException {
        importSynthetic();
        long plan = createPlan("synthetic-en");

        Run started = run("run", "start", "--plan", plan, "--provider", "mock", "--workspace", ws, "--json");
        assertThat(started.exit()).as(started.err()).isZero();
        JsonNode report = json(started);
        long runId = report.get("runId").longValue();
        assertThat(started.err()).contains("repertory: run " + runId + " executing")
                .doesNotContain("Head", "Pain", "Stitching", "MOCK[");
        assertThat(report.get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(report.get("dispatched").intValue()).isEqualTo(1);
        assertThat(report.get("succeeded").intValue()).isEqualTo(1);
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_candidate"))
                .containsExactly("3");

        byte[] database = Files.readAllBytes(ws.resolve("workspace.sqlite"));
        Run status = run("run", "status", "--run", runId, "--workspace", ws, "--json");
        assertThat(status.exit()).as(status.err()).isZero();
        assertThat(status.err()).isEmpty();
        JsonNode statusJson = json(status);
        assertThat(statusJson.get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(statusJson.get("scheduledPlanItems").longValue()).isEqualTo(3);
        assertThat(statusJson.get("workItems").get("total").intValue()).isEqualTo(1);
        assertThat(statusJson.get("workItems").get("byState").get("SUCCEEDED").intValue()).isEqualTo(1);
        assertThat(statusJson.get("reservation").isNull()).isTrue();
        assertThat(statusJson.get("unresolvedCharges")).isEmpty();
        assertThat(status.out()).doesNotContain("Head", "Pain", "Stitching", "MOCK[");
        assertThat(run("run", "status", "--run", runId, "--workspace", ws, "--json", "--jsonl").exit())
                .isEqualTo(2);
        Run statusText = run("run", "status", "--run", runId, "--workspace", ws);
        assertThat(statusText.exit()).as(statusText.err()).isZero();
        assertThat(statusText.out()).contains("Run " + runId + ": COMPLETED (mock)", "Failures: none");
        assertThat(Files.readAllBytes(ws.resolve("workspace.sqlite"))).isEqualTo(database);

        Run resumed = run("run", "resume", "--run", runId, "--workspace", ws, "--json");
        assertThat(resumed.exit()).as(resumed.err()).isZero();
        assertThat(resumed.err()).isEmpty();
        assertThat(json(resumed).get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(json(resumed).get("dispatched").intValue()).isZero();
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_candidate"))
                .containsExactly("3");

        Path out = Files.createDirectory(dir.resolve("out")).resolve("results.jsonl");
        Run exported = run("run", "export", "--run", runId, "--output", out, "--workspace", ws, "--json");
        assertThat(exported.exit()).as(exported.err()).isZero();
        JsonNode exportJson = json(exported);
        assertThat(exportJson.get("exported").intValue()).isEqualTo(3);
        assertThat(exportJson.get("notRedistributable").intValue()).isEqualTo(3);
        assertThat(exportJson.get("partial").booleanValue()).isFalse();
        assertThat(exportJson.get("notice").stringValue()).contains("must not be redistributed");
        List<String> lines = Files.readAllLines(out);
        assertThat(lines).hasSize(3).allSatisfy(line -> assertThat(line)
                .contains("\"origin\":\"MOCK\"", "\"targetText\":", "\"runId\":", "\"redistribution\":\"UNKNOWN\""));
        Path again = out.resolveSibling("again.jsonl");
        assertThat(run("run", "export", "--run", runId, "--output", again, "--workspace", ws).exit()).isZero();
        assertThat(Files.readAllBytes(again)).isEqualTo(Files.readAllBytes(out));
        assertThat(run("run", "export", "--run", runId, "--output", out, "--workspace", ws).exit()).isEqualTo(2);
        assertThat(run("run", "export", "--run", runId, "--output", ws.resolve("bad.jsonl"), "--workspace", ws)
                .exit()).isEqualTo(2);
        assertThat(Files.readAllBytes(ws.resolve("workspace.sqlite"))).isEqualTo(database);
    }

    @Test
    void paidStartRequiresBudgetOptInAndAllowedProviderBeforeCreatingARun() {
        ProviderPlans.importTree(ws, ProviderPlans.PERMITTED);
        long plan = ProviderPlans.create(ProviderPlans.DATASET, ws, PROFILE).planId();

        Run noBudget = run("run", "start", "--plan", plan, "--provider", "deepl", "--settings", EXAMPLE_SETTINGS,
                "--opt-in", "translate", "--workspace", ws);
        assertThat(noBudget.exit()).isEqualTo(2);
        assertThat(noBudget.err()).contains("budget");
        Run noOptIn = run("run", "start", "--plan", plan, "--provider", "deepl", "--settings", EXAMPLE_SETTINGS,
                "--budget", "EUR:1.00", "--workspace", ws);
        assertThat(noOptIn.exit()).isEqualTo(2);
        assertThat(noOptIn.err()).contains("opt-in");
        Run glossary = run("run", "start", "--plan", plan, "--provider", "deepl", "--settings", EXAMPLE_SETTINGS,
                "--budget", "EUR:1.00", "--opt-in", "translate,glossary_create", "--workspace", ws);
        assertThat(glossary.exit()).isEqualTo(2);
        assertThat(glossary.err()).contains("glossary operations are disabled");
        Run openAi = run("run", "start", "--plan", plan, "--provider", "openai", "--workspace", ws);
        assertThat(openAi.exit()).isEqualTo(2);
        assertThat(openAi.err()).contains("openai is dormant");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_run")).containsExactly("0");
    }

    @Test
    void unpermittedPlanIsRefusedWithExitThreeAndCreatesNoRun() {
        ProviderPlans.importTree(ws);
        long plan = ProviderPlans.create(ProviderPlans.DATASET, ws, PROFILE).planId();

        Run refused = run("run", "start", "--plan", plan, "--provider", "deepl", "--settings", EXAMPLE_SETTINGS,
                "--workspace", ws);

        assertThat(refused.exit()).isEqualTo(3);
        assertThat(refused.err()).contains("EXTERNAL_PROCESSING_NOT_PERMITTED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_run")).containsExactly("0");
    }

    @Test
    void memoryOnlyStartNeedsNoBudgetOptInOrReservation() throws IOException {
        TestMemory.importMemoryFixture("mem-a", ws, ProviderPlans.PERMITTED,
                "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", ws);
        TestMemory.importMemoryFixture("mem-b", ws, ProviderPlans.PERMITTED);
        assertThat(run("plan", "create", "--dataset", "mem-b", "--memory-only", "--workspace", ws).exit()).isZero();
        long plan = Long.parseLong(TestImports.rowsUnchecked(ws,
                "SELECT plan_id FROM translation_plan ORDER BY plan_id DESC LIMIT 1").getFirst());

        Run started = run("run", "start", "--plan", plan, "--provider", "mock", "--workspace", ws, "--json");

        assertThat(started.exit()).as(started.err()).isZero();
        JsonNode json = json(started);
        assertThat(json.get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM budget_reservation")).containsExactly("0");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_candidate"))
                .allSatisfy(count -> assertThat(Integer.parseInt(count)).isPositive());
        Path out = Files.createDirectory(dir.resolve("out")).resolve("local.jsonl");
        Run exported = run("run", "export", "--run", json.get("runId").longValue(), "--output", out,
                "--workspace", ws, "--json");
        assertThat(exported.exit()).as(exported.err()).isZero();
        JsonNode export = json(exported);
        assertThat(export.get("exported").intValue()).isPositive();
        assertThat(export.get("partial").booleanValue()).isTrue();
        assertThat(export.get("notRedistributable").intValue()).isEqualTo(export.get("exported").intValue());
        assertThat(export.get("coverage").get("byKind").get("UNMATCHED").intValue()).isPositive();
        assertThat(export.get("coverage").get("failures").toString()).contains("UNMATCHED");
    }

    @Test
    void reconcileFinishesAnUnresolvedAttemptAtomicallyWithoutCreatingCandidates() throws IOException {
        Path input = dir.resolve("one.jsonl");
        Files.writeString(input, "{\"datasetId\": \"one\", \"rowKey\": \"r1\", \"rubricId\": \"1\","
                + " \"chapterId\": 2, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"Sleep\"}\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "one", input, ws, null, null,
                List.of(ProviderPlans.PERMITTED)));
        long plan = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec()).create(new PlanRequest("one", null, PlanRequest.Filters.none(false), null,
                        false, null, null, null, null, PROFILE, null, ws)).planId();
        ProviderSettingsFile settings = new JsonProviderSettingsReader().read(EXAMPLE_SETTINGS);
        AtomicBoolean failSend = new AtomicBoolean(true);
        ProviderAdapters real = new ProviderAdapters(TestImports.CLOCK);
        RecordingCredentials credentials = new RecordingCredentials();
        ProviderFactory factory = (name, providerSettings) -> {
            TranslationProvider provider = switch (name) {
                case DEEPL -> new FailingProvider(real.create(name, providerSettings), failSend);
                case MOCK -> real.create(name, providerSettings);
                case OPENAI -> throw new AssertionError("unused provider");
            };
            return provider;
        };
        RunOrchestrator orchestrator = new RunOrchestrator(TestMemory.STORAGE, TestMemory.STORAGE,
                TestMemory.STORAGE, factory, new JsonProfileReader(), new JsonProviderSettingsReader(),
                new JsonExecutionContextCodec(), credentials, TestImports.CLOCK);
        String digest = TestImports.rowsUnchecked(ws,
                "SELECT plan_digest FROM translation_plan WHERE plan_id = " + plan).getFirst();
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(plan, null,
                ProviderName.DEEPL, settings, 1, 1, "EUR:1.00", ws));
        OptIn optIn = new OptIn(ProviderName.DEEPL, plan, digest, EnumSet.of(Operation.TRANSLATE));
        try {
            orchestrator.execute(ws, started.runId(), optIn);
            throw new AssertionError("send should have failed");
        } catch (IllegalStateException expected) {
            assertThat(expected).hasMessageContaining("send crashed");
        }
        assertThat(run("run", "resume", "--run", started.runId(), "--opt-in", "translate", "--workspace", ws)
                .exit()).isZero();
        assertThat(TestImports.rowsUnchecked(ws, "SELECT state FROM translation_run WHERE run_id = "
                + started.runId())).containsExactly("UNRESOLVED");

        Run status = run("run", "status", "--run", started.runId(), "--workspace", ws, "--json");
        assertThat(status.exit()).as(status.err()).isZero();
        JsonNode statusJson = json(status);
        assertThat(statusJson.get("state").stringValue()).isEqualTo("UNRESOLVED");
        assertThat(statusJson.get("reservation").get("unresolved").stringValue()).isNotEqualTo("0.000000");
        assertThat(statusJson.get("unresolvedCharges")).hasSize(1);
        assertThat(statusJson.get("unresolvedCharges").get(0).get("attempt").stringValue())
                .isEqualTo(started.runId() + ":1:1:TRANSLATE");

        byte[] before = Files.readAllBytes(ws.resolve("workspace.sqlite"));
        assertThat(run("run", "reconcile", "--run", started.runId(), "--attempt", "1", "--decision", "settle",
                "--reason", "missing amount", "--workspace", ws).exit()).isEqualTo(2);
        assertThat(run("run", "reconcile", "--run", started.runId(), "--attempt", "1", "--decision", "release",
                "--workspace", ws).exit()).isEqualTo(2);
        assertThat(Files.readAllBytes(ws.resolve("workspace.sqlite"))).isEqualTo(before);

        Run reconciled = run("run", "reconcile", "--run", started.runId(), "--attempt", "1", "--decision", "release",
                "--reason", "synthetic owner release", "--workspace", ws, "--json");
        assertThat(reconciled.exit()).as(reconciled.err()).isZero();
        assertThat(json(reconciled).get("alreadyApplied").booleanValue()).isFalse();
        Run repeated = run("run", "reconcile", "--run", started.runId(), "--attempt",
                started.runId() + ":1:1:TRANSLATE", "--decision", "release", "--reason", "repeat", "--workspace", ws,
                "--json");
        assertThat(repeated.exit()).as(repeated.err()).isZero();
        assertThat(json(repeated).get("alreadyApplied").booleanValue()).isTrue();
        assertThat(run("run", "reconcile", "--run", started.runId(), "--attempt", "1", "--decision", "settle",
                "--amount", "EUR:0.001000", "--reason", "conflict", "--workspace", ws).exit()).isEqualTo(2);
        assertThat(TestImports.rowsUnchecked(ws, "SELECT state || '|' || terminal_reason FROM work_item WHERE run_id = "
                + started.runId())).containsExactly("FAILED|OWNER_RECONCILED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT state FROM translation_attempt WHERE run_id = "
                + started.runId())).containsExactly("FAILED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT state FROM translation_run WHERE run_id = "
                + started.runId())).containsExactly("COMPLETED");
        assertThat(TestImports.rowsUnchecked(ws, "SELECT count(*) FROM translation_candidate")).containsExactly("0");
        JsonNode after = json(run("run", "status", "--run", started.runId(), "--workspace", ws, "--json"));
        assertThat(after.get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(after.get("unresolvedCharges")).isEmpty();
        assertThat(after.get("workItems").get("failures").get(0).get("reason").stringValue())
                .isEqualTo("OWNER_RECONCILED");
    }

    private static final class FailingProvider implements TranslationProvider {

        private final TranslationProvider delegate;
        private final AtomicBoolean fail;

        FailingProvider(TranslationProvider delegate, AtomicBoolean fail) {
            this.delegate = delegate;
            this.fail = fail;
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
            return delegate.measure(request);
        }

        @Override
        public PreparedRequest prepare(ProviderRequest request, VerifiedGlossary glossary) {
            return delegate.prepare(request, glossary);
        }

        @Override
        public ProviderOutcome send(PreparedRequest prepared, ConsumedPermit permit) {
            if (fail.get()) {
                throw new IllegalStateException("send crashed before the network call");
            }
            return delegate.send(prepared, permit);
        }
    }
}
