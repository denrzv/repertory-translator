package com.github.denrzv.repertorytranslator.application.execution;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.deepl.DeepLProvider;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.MockSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import com.github.denrzv.repertorytranslator.support.LoopbackDestinations;
import com.github.denrzv.repertorytranslator.support.MutableClock;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Optional pacing of external provider transmissions (design decision 8). */
class RequestPacingTest {

    private static final Path DEEPL_PROFILE = Path.of("src/test/resources/ledger/profile-deepl-100-eur.json");
    private static final String TRANSLATE_URL = "/v2/translate";
    private static final String SUCCESS = "{\"translations\":[{\"detected_source_language\":\"EN\","
            + "\"text\":\"перевод\",\"billed_characters\":6,\"model_type_used\":\"quality_optimized\"}]}";
    private static final String DATASET = "pacing";

    @TempDir
    Path workspace;

    @TempDir
    Path data;

    private final WireMockServer server = new WireMockServer(options()
            .bindAddress(LoopbackDestinations.LOOPBACK).dynamicPort());
    private final RecordingCredentials credentials = new RecordingCredentials();
    private final List<Long> sleeps = new ArrayList<>();
    private final List<Boolean> sleepsInTransaction = new ArrayList<>();
    private final List<Instant> sendStarts = new ArrayList<>();
    private final List<Instant> sendEnds = new ArrayList<>();
    private final List<String> sentRequestIds = new ArrayList<>();
    private final AtomicInteger transactionDepth = new AtomicInteger();
    private final AtomicInteger interruptOnSleep = new AtomicInteger();
    private Duration slowFirstDispatch = Duration.ZERO;
    private MutableClock clock;
    private Sleeper sleeper;
    private ProviderFactory factory;

    @BeforeEach
    void setUp() {
        server.start();
        server.stubFor(post(urlEqualTo(TRANSLATE_URL)).willReturn(okJson(SUCCESS)));
        clock = new MutableClock(Instant.parse("2026-12-16T10:00:00Z"));
        sleeper = millis -> {
            sleeps.add(millis);
            sleepsInTransaction.add(transactionDepth.get() > 0);
            clock.advance(Duration.ofMillis(millis));
            if (interruptOnSleep.get() == sleeps.size()) {
                throw new InterruptedException("synthetic interruption during pacing wait");
            }
        };
        LoopbackDestinations loopback = new LoopbackDestinations(server.port());
        factory = (name, settings) -> switch (name) {
            case MOCK -> new MockProvider(settings.dispatch());
            case DEEPL -> {
                DeepLProvider real = new DeepLProvider(settings.deepl(), settings.dispatch(), loopback, credentials,
                        clock);
                yield new RecordingProvider(real);
            }
            case OPENAI -> throw new AssertionError("unused provider");
        };
    }

    @AfterEach
    void tearDown() {
        Thread.interrupted();
        if (server.isRunning()) {
            server.stop();
        }
    }

    private static ProviderSettingsFile settings(int minIntervalMillis) {
        DeepLSettings deepl = new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", 50, 131_072, true, 3,
                10, 30, 60, 1_048_576);
        return new ProviderSettingsFile(new DispatchSettings(60, minIntervalMillis), new MockSettings(), deepl, null);
    }

    private static String row(String key, String id, String parent, String text) {
        return "{\"datasetId\": \"" + DATASET + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\""
                + (parent == null ? "" : ", \"parentId\": \"" + parent + "\"")
                + ", \"chapterId\": 2, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"" + text + "\"}";
    }

    private long threeRequestPlan() throws IOException {
        Path input = data.resolve(DATASET + ".jsonl");
        Files.writeString(input, String.join("\n", row("r1", "1", null, "Root"), row("r2", "2", "1", "Child"),
                row("r3", "3", "2", "Leaf")) + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", DATASET, input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        return new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec()).create(new PlanRequest(DATASET, null, PlanRequest.Filters.none(false), null,
                        false, null, null, null, null, DEEPL_PROFILE, null, workspace)).planId();
    }

    private RunOrchestrator orchestrator(ExecutionStorage storage, Sleeper pacing) {
        return new RunOrchestrator(storage, TestMemory.STORAGE, TestMemory.STORAGE, factory, new JsonProfileReader(),
                new JsonProviderSettingsReader(), new JsonExecutionContextCodec(), credentials, clock, pacing);
    }

    private RunOrchestrator.StartRequest startRequest(long planId, ProviderSettingsFile settings) {
        return new RunOrchestrator.StartRequest(planId, null, ProviderName.DEEPL, settings, "EUR:1.00", workspace);
    }

    private static OptIn optIn(RunOrchestrator.Started started) {
        return new OptIn(ProviderName.DEEPL, started.planId(), started.planDigest(), EnumSet.of(Operation.TRANSLATE));
    }

    @Test
    void threeRequestsAreSpacedExactlyOnceWithoutAnOpenTransaction() throws IOException {
        long planId = threeRequestPlan();
        ExecutionStorage storage = new TrackingExecutionStorage(TestMemory.STORAGE, transactionDepth);
        RunOrchestrator orchestrator = orchestrator(storage, sleeper);
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId, settings(1000)));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(3);
        assertThat(report.succeeded()).isEqualTo(3);
        assertThat(server.getAllServeEvents()).hasSize(3);
        server.verify(3, postRequestedFor(urlEqualTo(TRANSLATE_URL)));
        assertThat(sentRequestIds).hasSize(3).doesNotHaveDuplicates();
        assertThat(sendStarts).hasSize(3);
        for (int i = 1; i < sendStarts.size(); i++) {
            assertThat(Duration.between(sendStarts.get(i - 1), sendStarts.get(i)).toMillis())
                    .as("spacing between transmission %s and %s", i, i + 1).isGreaterThanOrEqualTo(1000L);
        }
        assertThat(sleeps).containsExactly(1000L, 1000L);
        assertThat(sleepsInTransaction).containsOnly(false);
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL)).withRequestBody(containing("\"text\":[\"Root\"]")));
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL)).withRequestBody(containing("\"text\":[\"Child\"]")));
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL)).withRequestBody(containing("\"text\":[\"Leaf\"]")));
    }

    @Test
    void slowFirstDispatchSpacesTheNextSendFromThePreviousCompletion() throws IOException {
        long planId = threeRequestPlan();
        slowFirstDispatch = Duration.ofMillis(300);
        RunOrchestrator orchestrator = orchestrator(
                new TrackingExecutionStorage(TestMemory.STORAGE, transactionDepth), sleeper);
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId, settings(1000)));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(3);
        assertThat(server.getAllServeEvents()).hasSize(3);
        assertThat(sendStarts).hasSize(3);
        assertThat(sendEnds).hasSize(3);
        assertThat(Duration.between(sendEnds.get(0), sendStarts.get(1)).toMillis()).isGreaterThanOrEqualTo(1000L);
        assertThat(Duration.between(sendEnds.get(1), sendStarts.get(2)).toMillis()).isGreaterThanOrEqualTo(1000L);
        assertThat(sleeps).containsExactly(1000L, 1000L);
        assertThat(sleepsInTransaction).containsOnly(false);
    }

    @Test
    void defaultSettingsSendWithoutWaiting() throws IOException {
        long planId = threeRequestPlan();
        RunOrchestrator orchestrator = orchestrator(new TrackingExecutionStorage(TestMemory.STORAGE, transactionDepth),
                sleeper);
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId, settings(0)));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(3);
        assertThat(server.getAllServeEvents()).hasSize(3);
        assertThat(sleeps).isEmpty();
        assertThat(sendStarts).allSatisfy(start -> assertThat(start).isEqualTo(clockStart()));
    }

    private static Instant clockStart() {
        return Instant.parse("2026-12-16T10:00:00Z");
    }

    @Test
    void resumePacesRemainingRequestsWithoutResendingCompletedOnes() throws IOException {
        long planId = threeRequestPlan();
        FailingExecutionStorage failing = new FailingExecutionStorage(TestMemory.STORAGE);
        RunOrchestrator first = orchestrator(failing, sleeper);
        RunOrchestrator.Started started = first.start(startRequest(planId, settings(1000)));
        failing.failAfterCall(4);
        failing.resetCalls();

        assertThatThrownBy(() -> first.execute(workspace, started.runId(), optIn(started)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("injected crash");
        assertThat(server.getAllServeEvents()).hasSize(1);
        assertThat(TestImports.rowsUnchecked(workspace, "SELECT state FROM work_item WHERE run_id = "
                + started.runId() + " ORDER BY position")).containsExactly("SUCCEEDED", "PENDING", "PENDING");

        sleeps.clear();
        sleepsInTransaction.clear();
        sendStarts.clear();
        sentRequestIds.clear();
        transactionDepth.set(0);
        clock = new MutableClock(Instant.parse("2026-12-16T10:00:05Z"));
        Sleeper resumeSleeper = millis -> {
            sleeps.add(millis);
            sleepsInTransaction.add(transactionDepth.get() > 0);
            clock.advance(Duration.ofMillis(millis));
        };
        RunOrchestrator resumed = orchestrator(new TrackingExecutionStorage(TestMemory.STORAGE, transactionDepth),
                resumeSleeper);
        ResumeService service = new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, resumed);

        RunOrchestrator.ExecutionReport report = service.resume(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(2);
        assertThat(server.getAllServeEvents()).hasSize(3);
        assertThat(sentRequestIds).hasSize(2).doesNotHaveDuplicates();
        assertThat(sleeps).containsExactly(1000L);
        assertThat(sleepsInTransaction).containsOnly(false);
        assertThat(Duration.between(sendStarts.get(0), sendStarts.get(1)).toMillis()).isGreaterThanOrEqualTo(1000L);
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL)).withRequestBody(containing("\"text\":[\"Root\"]")));
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL)).withRequestBody(containing("\"text\":[\"Child\"]")));
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL)).withRequestBody(containing("\"text\":[\"Leaf\"]")));
    }

    @Test
    void mockRunNeverWaitsEvenWithPositiveInterval() throws IOException {
        long planId = threeRequestPlan();
        ProviderSettingsFile mockSettings = new ProviderSettingsFile(new DispatchSettings(60, 1000),
                new MockSettings(), null, null);
        RunOrchestrator orchestrator = orchestrator(new TrackingExecutionStorage(TestMemory.STORAGE, transactionDepth),
                sleeper);
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(planId, null,
                ProviderName.MOCK, mockSettings, null, workspace));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), null);

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(1);
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(sleeps).isEmpty();
    }

    @Test
    void interruptedWaitStopsThePassWithoutSendingAnythingFurther() throws IOException {
        long planId = threeRequestPlan();
        interruptOnSleep.set(1);
        RunOrchestrator orchestrator = orchestrator(new TrackingExecutionStorage(TestMemory.STORAGE, transactionDepth),
                sleeper);
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId, settings(1000)));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        Thread.interrupted();
        assertThat(report.state()).isEqualTo(RunState.ACTIVE);
        assertThat(report.dispatched()).isEqualTo(1);
        assertThat(report.succeeded()).isEqualTo(1);
        assertThat(server.getAllServeEvents()).hasSize(1);
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL))
                .withRequestBody(containing("\"text\":[\"Root\"]")));
        assertThat(sleeps).containsExactly(1000L);
        assertThat(sleepsInTransaction).containsOnly(false);
        assertThat(TestImports.rowsUnchecked(workspace, "SELECT state FROM work_item WHERE run_id = "
                + started.runId() + " ORDER BY position")).containsExactly("SUCCEEDED", "PENDING", "PENDING");
        assertThat(TestImports.rowsUnchecked(workspace, "SELECT count(*) FROM translation_attempt WHERE run_id = "
                + started.runId())).containsExactly("1");
    }

    private final class RecordingProvider implements TranslationProvider {

        private final TranslationProvider delegate;

        RecordingProvider(TranslationProvider delegate) {
            this.delegate = delegate;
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
            if (!slowFirstDispatch.isZero() && sendStarts.isEmpty()) {
                clock.advance(slowFirstDispatch);
            }
            sendStarts.add(clock.instant());
            sentRequestIds.add(prepared.requestId());
            ProviderOutcome outcome = delegate.send(prepared, permit);
            sendEnds.add(clock.instant());
            return outcome;
        }
    }

    private static final class TrackingExecutionStorage implements ExecutionStorage {

        private final ExecutionStorage delegate;
        private final AtomicInteger depth;

        TrackingExecutionStorage(ExecutionStorage delegate, AtomicInteger depth) {
            this.delegate = delegate;
            this.depth = depth;
        }

        @Override
        public <T> T inExecutionTransaction(Path workspace, Transaction<T> work) {
            return delegate.inExecutionTransaction(workspace, transaction -> {
                depth.incrementAndGet();
                try {
                    return work.run(transaction);
                } finally {
                    depth.decrementAndGet();
                }
            });
        }
    }

    private static final class FailingExecutionStorage implements ExecutionStorage {

        private final ExecutionStorage delegate;
        private final AtomicInteger calls = new AtomicInteger();
        private int failCall = -1;

        FailingExecutionStorage(ExecutionStorage delegate) {
            this.delegate = delegate;
        }

        void failAfterCall(int call) {
            this.failCall = call;
        }

        void resetCalls() {
            calls.set(0);
        }

        @Override
        public <T> T inExecutionTransaction(Path workspace, Transaction<T> work) {
            int call = calls.incrementAndGet();
            return delegate.inExecutionTransaction(workspace, transaction -> {
                T result = work.run(transaction);
                if (call == failCall) {
                    throw new IllegalStateException("injected crash after transaction body");
                }
                return result;
            });
        }
    }
}
