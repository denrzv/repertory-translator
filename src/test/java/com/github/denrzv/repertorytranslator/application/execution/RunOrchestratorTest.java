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
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.execution.Attempt;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptState;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.MockSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import com.github.denrzv.repertorytranslator.support.LoopbackDestinations;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tasks 4.1–4.3: run start, atomic checkpointing, fault rollback and completion semantics. */
class RunOrchestratorTest {

    private static final Path DEEPL_PROFILE = Path.of("src/test/resources/ledger/profile-deepl-100-eur.json");
    private static final DeepLSettings DEEPL = new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized", 50,
            131_072, true, 3, 10, 30, 60, 1_048_576);
    private static final ProviderSettingsFile SETTINGS = new ProviderSettingsFile(DispatchSettings.DEFAULT,
            new MockSettings(), DEEPL, null);
    private static final String TRANSLATE_URL = "/v2/translate";
    private static final String UNBILLED_RESPONSE = "{\"translations\":[{\"detected_source_language\":\"EN\","
            + "\"text\":\"Сон\",\"model_type_used\":\"quality_optimized\"}]}";
    private static final String BUSY_RESPONSE = "{\"message\":\"busy\"}";
    private static final String BAD_REQUEST_RESPONSE = "{\"message\":\"bad request\"}";
    private static final String ORDER_BY_POSITION = " ORDER BY position";
    private static final String ORDER_BY_ATTEMPT = " ORDER BY position, sequence";
    private static final String ORDER_BY_SEQUENCE = " ORDER BY sequence";
    private static final String ORDER_BY_CANDIDATE = " ORDER BY candidate_id";
    private static final String ORDER_BY_ACCOUNTING = " ORDER BY reservation_id, sequence";
    private static final String ORDER_BY_USAGE = " ORDER BY run_id, sequence";
    private static final String CANDIDATES_SNAPSHOT = "SELECT * FROM translation_candidate" + ORDER_BY_CANDIDATE;
    private static final String ACCOUNTING_SNAPSHOT = "SELECT * FROM accounting_event" + ORDER_BY_ACCOUNTING;
    private static final String USAGE_SNAPSHOT = "SELECT * FROM usage_event" + ORDER_BY_USAGE;
    private static final String SELECTION_SNAPSHOT = "SELECT * FROM active_translation" + ORDER_BY_SEQUENCE;
    private static final String ZERO_BALANCES = "0|0|0";
    private static final String SETTLED_500_BALANCES = "0|500|0";
    private static final String PENDING_STATE = "PENDING";
    private static final String TRANSLATION_ATTEMPT_COUNT = "SELECT count(*) FROM translation_attempt";
    private static final String ACCOUNTING_EVENT_COUNT = "SELECT count(*) FROM accounting_event";
    private static final String ZERO_HOLD_DATASET = "zero-hold";
    private static final String THREE_HUNDRED_MICRO_EUR = "EUR:0.000300";
    private static final String CONFLICT_REASON = "conflict";
    private static final String CONFLICTING_MESSAGE = "conflicting";
    private static final String SUCCEEDED_STATE = "SUCCEEDED";
    private static final String ATTEMPT_SUCCEEDED = "SUCCEEDED|null|null";
    private static final String WORK_ITEM_REJECTED = "FAILED|REJECTED";
    private static final String ATTEMPT_REJECTED_400 = "FAILED|REJECTED|HTTP_400";
    private static final String ATTEMPT_AMBIGUOUS_500 = "UNRESOLVED|AMBIGUOUS|HTTP_500";
    private static final String ATTEMPT_AMBIGUOUS_500_FAILED = "FAILED|AMBIGUOUS|HTTP_500";
    private static final String WORK_ITEM_OWNER_RECONCILED = "FAILED|OWNER_RECONCILED";

    @TempDir
    Path workspace;

    @TempDir
    Path data;

    private final WireMockServer server = new WireMockServer(options()
            .bindAddress(LoopbackDestinations.LOOPBACK).dynamicPort());
    private RecordingCredentials credentials = new RecordingCredentials();
    private final Observation observation = new Observation();

    private ProviderFactory factory() {
        if (!server.isRunning()) {
            server.start();
        }
        LoopbackDestinations loopback = new LoopbackDestinations(server.port());
        return (name, settings) -> switch (name) {
            case MOCK -> new MockProvider(settings.dispatch());
            case DEEPL -> {
                DeepLProvider real = new DeepLProvider(settings.deepl(), settings.dispatch(), loopback, credentials,
                        TestImports.CLOCK);
                yield new ObservingProvider(real, workspace, observation);
            }
            case OPENAI -> throw new AssertionError("unused provider");
        };
    }

    private RunOrchestrator orchestrator() {
        return orchestrator(TestMemory.STORAGE);
    }

    private RunOrchestrator orchestrator(ExecutionStorage storage) {
        return new RunOrchestrator(storage, TestMemory.STORAGE, TestMemory.STORAGE, factory(), new JsonProfileReader(),
                new JsonProviderSettingsReader(), new JsonExecutionContextCodec(), credentials, TestImports.CLOCK);
    }

    @AfterEach
    void stopServer() {
        if (server.isRunning()) {
            server.stop();
        }
    }

    private long importAndPlan(String dataset, String... rows) throws IOException {
        return importAndPlan(dataset, DEEPL_PROFILE, rows);
    }

    private long importAndPlan(String dataset, Boolean memoryOnlyFlag, String... rows) throws IOException {
        return importAndPlan(dataset, Boolean.TRUE.equals(memoryOnlyFlag) ? null : DEEPL_PROFILE, rows);
    }

    private long importAndPlan(String dataset, Path profile, String... rows) throws IOException {
        Path input = data.resolve(dataset + ".jsonl");
        Files.writeString(input, String.join("\n", rows) + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", dataset, input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        PlanService.Created created = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
                new JsonProfileReader(), new JsonReportCodec()).create(new PlanRequest(dataset, null,
                        new PlanRequest.Filters(false, List.of(), List.of(), List.of(), List.of(), List.of(),
                                List.of(), List.of(), List.of()), null, profile == null, null, null, null, null,
                        profile, null, workspace));
        return created.planId();
    }

    private static String row(String dataset, String key, String id, String parent, String text) {
        return "{\"datasetId\": \"" + dataset + "\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\""
                + (parent == null ? "" : ", \"parentId\": \"" + parent + "\"")
                + ", \"chapterId\": 2, \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\","
                + " \"sourceText\": \"" + text + "\"}";
    }

    private long singleRowPlan(String dataset) throws IOException {
        return importAndPlan(dataset, row(dataset, "r1", "1", null, "Sleep"));
    }

    private RunOrchestrator.StartRequest startRequest(long planId) {
        return new RunOrchestrator.StartRequest(planId, null, ProviderName.DEEPL, SETTINGS, "EUR:1.00", workspace);
    }

    private static OptIn optIn(RunOrchestrator.Started started) {
        return new OptIn(ProviderName.DEEPL, started.planId(), started.planDigest(), EnumSet.of(Operation.TRANSLATE));
    }

    private void stubSuccess() {
        server.stubFor(post(urlEqualTo(TRANSLATE_URL)).willReturn(okJson(
                "{\"translations\":[{\"detected_source_language\":\"EN\",\"text\":\"Сон\","
                        + "\"billed_characters\":5,\"model_type_used\":\"quality_optimized\"}]}")));
    }

    private List<String> rows(String sql) {
        return TestImports.rowsUnchecked(workspace, sql);
    }

    private void execute(String sql) {
        try {
            TestImports.execute(workspace, sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private RunState runState(long runId) {
        return RunState.valueOf(rows("SELECT state FROM translation_run WHERE run_id = " + runId).getFirst());
    }

    private List<String> workItemStates(long runId) {
        return rows("SELECT state FROM work_item WHERE run_id = " + runId + ORDER_BY_POSITION);
    }

    private List<String> workItemOutcomes(long runId) {
        return rows("SELECT state || '|' || COALESCE(terminal_reason, 'null') FROM work_item WHERE run_id = "
                + runId + ORDER_BY_POSITION);
    }

    private List<String> attemptStates(long runId) {
        return rows("SELECT state FROM translation_attempt WHERE run_id = " + runId
                + ORDER_BY_ATTEMPT);
    }

    private List<String> attemptOutcomes(long runId) {
        return rows("SELECT state || '|' || COALESCE(failure_kind, 'null') || '|' || COALESCE(reason, 'null')"
                + " FROM translation_attempt WHERE run_id = " + runId + ORDER_BY_ATTEMPT);
    }

    private List<String> ledgerBalances() {
        return rows("SELECT outstanding_minor || '|' || settled_minor || '|' || unresolved_minor"
                + " FROM budget_ledger_projection");
    }

    private List<String> candidateCounts(long runId) {
        return rows("SELECT count(*) FROM translation_candidate WHERE run_id = " + runId);
    }

    private RunStatusService.Status status(long runId) {
        return new RunStatusService(TestMemory.STORAGE).status(runId, workspace);
    }

    @Test
    void refusesUnknownPlanStaleDigestAndUnpermittedPlan() throws IOException {
        Path input = data.resolve("denied.jsonl");
        Files.writeString(input, row("denied", "r1", "1", null, "Sleep") + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "denied", input, workspace, null, null,
                List.of()));
        long deniedPlan = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec()).create(new PlanRequest("denied", null, new PlanRequest.Filters(false,
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()),
                        null, false, null, null, null, null, DEEPL_PROFILE, null, workspace)).planId();
        RunOrchestrator orchestrator = new RunOrchestrator(TestMemory.STORAGE, TestMemory.STORAGE,
                TestMemory.STORAGE, factory(), new JsonProfileReader(), new JsonProviderSettingsReader(),
                new JsonExecutionContextCodec(), credentials, TestImports.CLOCK);

        assertThatThrownBy(() -> orchestrator.start(new RunOrchestrator.StartRequest(999, null, ProviderName.DEEPL,
                SETTINGS, "EUR:1.00", workspace))).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("unknown plan 999");
        assertThatThrownBy(() -> orchestrator.start(new RunOrchestrator.StartRequest(deniedPlan, "b".repeat(64),
                ProviderName.DEEPL, SETTINGS, "EUR:1.00", workspace))).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("digest");
        long allowedPlan = singleRowPlan("allowed");
        assertThatThrownBy(() -> orchestrator.start(new RunOrchestrator.StartRequest(deniedPlan, null,
                ProviderName.DEEPL, SETTINGS, "EUR:1.00", workspace))).isInstanceOf(InputRejected.class)
                .hasMessageContaining("not dispatchable").hasMessageContaining("EXTERNAL_PROCESSING_NOT_PERMITTED");
        assertThat(rows("SELECT count(*) FROM translation_run")).containsExactly("0");
        assertThat(rows("SELECT count(*) FROM budget_reservation")).containsExactly("0");
        assertThat(allowedPlan).isPositive();
    }

    @Test
    void executionRefusesTamperedPlanBindingBeforeAnyDispatch() throws IOException {
        long planId = singleRowPlan("tampered");
        stubSuccess();
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));
        execute("UPDATE translation_plan SET memory_revision = memory_revision + 1 WHERE plan_id = " + planId);

        assertThatThrownBy(() -> orchestrator.execute(workspace, started.runId(), optIn(started)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("memory revision");
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly(PENDING_STATE);
    }

    @Test
    void successCommitsPreDispatchBeforeHttpAndPostResponseAtomically() throws IOException {
        long planId = singleRowPlan("success");
        stubSuccess();
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(1);
        assertThat(report.succeeded()).isEqualTo(1);
        assertThat(server.getAllServeEvents()).hasSize(1);
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL)));
        assertThat(observation.statesAtSend()).containsExactly("IN_FLIGHT|IN_FLIGHT");
        assertThat(observation.reserveEventsAtSend()).containsExactly("1");
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly("SUCCEEDED");
        assertThat(rows("SELECT state || '|' || contract_version || '|' || length(settings_fingerprint) || '|'"
                + " || length(payload_digest) || '|' || reservation_id FROM translation_attempt WHERE run_id = "
                + started.runId())).containsExactly("SUCCEEDED|deepl-translate-v1|64|64|run-" + started.runId());
        assertThat(rows("SELECT reserved_amount_minor FROM usage_event WHERE run_id = " + started.runId()))
                .containsExactly("500");
        assertThat(rows("SELECT outstanding_minor || '|' || settled_minor || '|' || unresolved_minor"
                + " FROM budget_ledger_projection WHERE reservation_id = '" + started.reservationId() + "'"))
                .containsExactly(SETTLED_500_BALANCES);
        assertThat(rows("SELECT origin || '|' || quality || '|' || provider || '|' || model_type || '|' ||"
                + " length(settings_fingerprint) FROM translation_candidate WHERE run_id = " + started.runId()))
                .containsExactly("PROVIDER|MACHINE_TRANSLATED|deepl|quality_optimized|64");
        assertThat(rows("SELECT count(*) FROM active_translation WHERE run_id = " + started.runId()))
                .containsExactly("1");
        assertThat(rows("SELECT state FROM translation_run WHERE run_id = " + started.runId()))
                .containsExactly("COMPLETED");
    }

    @Test
    void preDispatchFaultRollsBackAndSendsNoRequest() throws IOException {
        long planId = singleRowPlan("pre-fault");
        stubSuccess();
        FaultingExecutionStorage storage = new FaultingExecutionStorage(TestMemory.STORAGE);
        RunOrchestrator orchestrator = orchestrator(storage);
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));
        storage.resetCalls();
        storage.failCallAfterBody(2);

        assertThatThrownBy(() -> orchestrator.execute(workspace, started.runId(), optIn(started)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("injected failure");

        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly(PENDING_STATE);
        assertThat(rows(TRANSLATION_ATTEMPT_COUNT)).containsExactly("0");
        assertThat(rows(ACCOUNTING_EVENT_COUNT)).containsExactly("0");
        assertThat(rows("SELECT outstanding_minor || '|' || settled_minor FROM budget_ledger_projection"))
                .containsExactly("0|0");
    }

    @Test
    void postResponseFaultRollsBackEverythingAndNeverRetriesAmbiguousState() throws IOException {
        long planId = singleRowPlan("post-fault");
        stubSuccess();
        FaultingExecutionStorage storage = new FaultingExecutionStorage(TestMemory.STORAGE);
        RunOrchestrator orchestrator = orchestrator(storage);
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));
        storage.resetCalls();
        storage.failCallAfterBody(3);

        assertThatThrownBy(() -> orchestrator.execute(workspace, started.runId(), optIn(started)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("injected failure");

        assertThat(server.getAllServeEvents()).hasSize(1);
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly("IN_FLIGHT");
        assertThat(rows("SELECT state FROM translation_attempt WHERE run_id = " + started.runId()))
                .containsExactly("IN_FLIGHT");
        assertThat(rows("SELECT outstanding_minor || '|' || settled_minor || '|' || unresolved_minor"
                + " FROM budget_ledger_projection")).containsExactly("500|0|0");
        assertThat(rows("SELECT count(*) FROM usage_event")).containsExactly("0");
        assertThat(rows("SELECT count(*) FROM translation_candidate")).containsExactly("0");
        assertThat(rows("SELECT count(*) FROM active_translation")).containsExactly("0");
        assertThat(rows("SELECT group_concat(kind, ',') FROM accounting_event")).containsExactly("RESERVE");

        storage.clearFaults();
        RunOrchestrator.ExecutionReport resumed = orchestrator.execute(workspace, started.runId(), optIn(started));
        assertThat(resumed.dispatched()).isZero();
        assertThat(server.getAllServeEvents()).hasSize(1);
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly("IN_FLIGHT");
    }

    @Test
    void publicationMembershipAndReservationCommitTogetherOrRollBack() throws IOException {
        long planId = singleRowPlan("publish");
        stubSuccess();
        FaultingExecutionStorage membership = new FaultingExecutionStorage(TestMemory.STORAGE);
        membership.beforeCall(1, () -> {
            try {
                TestImports.execute(workspace, "DELETE FROM work_item WHERE rowid IN (SELECT w.rowid FROM work_item w"
                        + " JOIN translation_run r ON r.run_id = w.run_id WHERE r.status = 'STAGING')");
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        RunOrchestrator first = orchestrator(membership);
        assertThatThrownBy(() -> first.start(startRequest(planId)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("membership");
        assertThat(rows("SELECT count(*) FROM translation_run WHERE status = 'PUBLISHED'")).containsExactly("0");
        assertThat(rows("SELECT count(*) FROM budget_reservation")).containsExactly("0");

        execute("DELETE FROM work_item");
        execute("DELETE FROM translation_run");
        FaultingExecutionStorage publication = new FaultingExecutionStorage(TestMemory.STORAGE);
        publication.failCallAfterBody(1);
        RunOrchestrator second = orchestrator(publication);
        assertThatThrownBy(() -> second.start(startRequest(planId)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("injected failure");
        assertThat(rows("SELECT status FROM translation_run")).containsExactly("STAGING");
        assertThat(rows("SELECT count(*) FROM budget_reservation")).containsExactly("0");
    }

    @Test
    void duplicateOutcomeReplayIsIdempotentAndConflictingReplayChangesNothing() throws IOException {
        long planId = singleRowPlan("replay");
        stubSuccess();
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));
        orchestrator.execute(workspace, started.runId(), optIn(started));
        AttemptRef ref = new AttemptRef(started.runId(), 1, 1, Operation.TRANSLATE);
        List<String> candidateBefore = rows(CANDIDATES_SNAPSHOT);
        List<String> selectionBefore = rows(SELECTION_SNAPSHOT);

        ProviderOutcome.Translated replay = (ProviderOutcome.Translated) observation.lastOutcome();
        RunOrchestrator.OutcomeReport report = orchestrator.persistOutcome(workspace, ref, replay);
        assertThat(report.alreadyReconciled()).isTrue();
        assertThat(report.runState()).isEqualTo(RunState.COMPLETED);
        assertThat(rows(CANDIDATES_SNAPSHOT)).isEqualTo(candidateBefore);
        assertThat(rows(SELECTION_SNAPSHOT)).isEqualTo(selectionBefore);
        assertThat(server.getAllServeEvents()).hasSize(1);

        ProviderOutcome.Translated conflicting = new ProviderOutcome.Translated(replay.meta(),
                java.util.Map.of(replay.translations().keySet().iterator().next(), "Другой перевод"), replay.usage(),
                List.of());
        assertThatThrownBy(() -> orchestrator.persistOutcome(workspace, ref, conflicting))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(CONFLICTING_MESSAGE + " candidate");
        ProviderOutcome.Failed conflictingOutcome = new ProviderOutcome.Failed(replay.meta(), FailureKind.REJECTED,
                "HTTP_400", null, ProviderUsage.UNKNOWN);
        assertThatThrownBy(() -> orchestrator.persistOutcome(workspace, ref, conflictingOutcome))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(CONFLICTING_MESSAGE + " repeated usage outcome");
        assertThat(rows(CANDIDATES_SNAPSHOT)).isEqualTo(candidateBefore);
        assertThat(rows(SELECTION_SNAPSHOT)).isEqualTo(selectionBefore);
        assertThat(rows("SELECT count(*) FROM usage_event")).containsExactly("1");
    }

    @Test
    void conflictingSelectionReplayIsRefusedWithoutCandidateOrSelectionChanges() throws IOException {
        long planId = singleRowPlan("selection-conflict");
        stubSuccess();
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));
        orchestrator.execute(workspace, started.runId(), optIn(started));
        AttemptRef ref = new AttemptRef(started.runId(), 1, 1, Operation.TRANSLATE);
        ProviderOutcome.Translated replay = (ProviderOutcome.Translated) observation.lastOutcome();
        List<String> candidateBefore = rows(CANDIDATES_SNAPSHOT);
        execute("UPDATE active_translation SET candidate_id = NULL WHERE run_id = " + started.runId());
        List<String> selectionBefore = rows(SELECTION_SNAPSHOT);

        assertThatThrownBy(() -> orchestrator.persistOutcome(workspace, ref, replay))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(CONFLICTING_MESSAGE + " selection");

        assertThat(rows(CANDIDATES_SNAPSHOT)).isEqualTo(candidateBefore);
        assertThat(rows(SELECTION_SNAPSHOT)).isEqualTo(selectionBefore);
    }

    @Test
    void completedRunMayContainSuccessfulAndFailedItemsWhileUnresolvedBlocksCompletion() throws IOException {
        long twoRows = importAndPlan("completion", row("completion", "r1", "1", null, "Root"),
                row("completion", "r2", "2", "1", "Child"));
        server.stubFor(post(urlEqualTo(TRANSLATE_URL)).withRequestBody(containing("\"text\":[\"Root\"]"))
                .willReturn(okJson("{\"translations\":[{\"detected_source_language\":\"EN\",\"text\":\"Корень\","
                        + "\"billed_characters\":4,\"model_type_used\":\"quality_optimized\"}]}")));
        server.stubFor(post(urlEqualTo(TRANSLATE_URL)).withRequestBody(containing("\"text\":[\"Child\"]"))
                .willReturn(okJson("{\"translations\":[{\"detected_source_language\":\"EN\",\"text\":\"\","
                        + "\"billed_characters\":5,\"model_type_used\":\"quality_optimized\"}]}")));
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(twoRows));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(2);
        assertThat(report.succeeded()).isEqualTo(1);
        assertThat(report.failed()).isEqualTo(1);
        assertThat(server.getAllServeEvents()).hasSize(2);
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId() + ORDER_BY_POSITION))
                .containsExactly("SUCCEEDED", "FAILED");
        assertThat(rows("SELECT terminal_reason FROM work_item WHERE run_id = " + started.runId()
                + ORDER_BY_POSITION)).containsExactly("null", "INVALID_OUTPUT");
        assertThat(rows("SELECT settled_minor FROM budget_ledger_projection")).containsExactly("900");
    }

    @Test
    void ambiguousOutcomeHoldsChargeAndLeavesRunUnresolvedWithoutRetry() throws IOException {
        long planId = singleRowPlan("ambiguous");
        server.stubFor(post(urlEqualTo(TRANSLATE_URL)).willReturn(com.github.tomakehurst.wiremock.client.WireMock
                .aResponse().withStatus(500).withBody(BUSY_RESPONSE)));
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.UNRESOLVED);
        assertThat(report.unresolved()).isEqualTo(1);
        assertThat(server.getAllServeEvents()).hasSize(1);
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly("UNRESOLVED");
        assertThat(rows("SELECT state FROM translation_attempt WHERE run_id = " + started.runId()))
                .containsExactly("UNRESOLVED");
        assertThat(rows("SELECT unresolved_minor || '|' || outstanding_minor FROM budget_ledger_projection"))
                .containsExactly("500|0");

        RunOrchestrator.ExecutionReport again = orchestrator.execute(workspace, started.runId(), optIn(started));
        assertThat(again.dispatched()).isZero();
        assertThat(again.state()).isEqualTo(RunState.UNRESOLVED);
        assertThat(server.getAllServeEvents()).hasSize(1);
    }

    @Test
    void unauthorizedAndExhaustedRequestsAreRefusedBeforeAnyByte() throws IOException {
        long planId = singleRowPlan("refusal");
        stubSuccess();
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));

        RunOrchestrator.ExecutionReport unauthorized = orchestrator.execute(workspace, started.runId(), null);
        assertThat(unauthorized.dispatched()).isZero();
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(rows("SELECT state || '|' || terminal_reason FROM work_item WHERE run_id = "
                + started.runId())).containsExactly("FAILED|NO_OPT_IN");
        assertThat(rows("SELECT outstanding_minor FROM budget_ledger_projection")).containsExactly("0");
    }

    @Test
    void reservationExhaustedBeforeDispatchRecordsReasonAndKeepsReservationUnchanged() throws IOException {
        long planId = singleRowPlan("exhausted");
        stubSuccess();
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(planId, null,
                ProviderName.DEEPL, SETTINGS, "EUR:0.000001", workspace));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.dispatched()).isZero();
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(rows("SELECT state || '|' || terminal_reason FROM work_item WHERE run_id = "
                + started.runId())).containsExactly("FAILED|RESERVATION_EXHAUSTED");
        assertThat(rows(TRANSLATION_ATTEMPT_COUNT)).containsExactly("0");
        assertThat(rows(ACCOUNTING_EVENT_COUNT)).containsExactly("0");
        assertThat(rows("SELECT outstanding_minor || '|' || settled_minor || '|' || unresolved_minor"
                + " FROM budget_ledger_projection")).containsExactly(ZERO_BALANCES);
        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
    }

    @Test
    void memoryOnlyRunCreatesNoReservationAndDispatchesNothing() throws IOException {
        long planId = importAndPlan("memory", Boolean.TRUE, row("memory", "r1", "1", null, "Sleep"));
        RunOrchestrator orchestrator = orchestrator(TestMemory.STORAGE);
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(planId, null,
                ProviderName.MOCK, null, null, workspace));

        assertThat(started.reservationId()).isNull();
        assertThat(rows("SELECT count(*) FROM budget_reservation")).containsExactly("0");
        assertThat(rows("SELECT state FROM translation_run WHERE run_id = " + started.runId()))
                .containsExactly("ACTIVE");
        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(),
                new OptIn(ProviderName.MOCK, started.planId(), started.planDigest(), EnumSet.noneOf(Operation.class)));
        assertThat(report.dispatched()).isZero();
        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(rows("SELECT state || '|' || terminal_reason FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly("FAILED|UNMATCHED");
    }

    @Test
    void executionReusesVerifiedContextAndDoesNotScanWorkItemsPerResponse() throws IOException {
        List<String> rows = new ArrayList<>();
        rows.add(row("many", "root", "1", null, "Root"));
        for (int i = 1; i < 120; i++) {
            rows.add(row("many", "r" + i, Integer.toString(i + 1), "1", "label " + i));
        }
        long planId = importAndPlan("many", rows.toArray(String[]::new));
        CountingRunStorage runStorage = new CountingRunStorage(TestMemory.STORAGE);
        AtomicInteger providerCreates = new AtomicInteger();
        ProviderFactory baseFactory = factory();
        ProviderFactory countingFactory = (name, settings) -> {
            providerCreates.incrementAndGet();
            return baseFactory.create(name, settings);
        };
        CountingExecutionStorage executionStorage = new CountingExecutionStorage(TestMemory.STORAGE);
        RunOrchestrator orchestrator = new RunOrchestrator(executionStorage, runStorage, TestMemory.STORAGE,
                countingFactory, new JsonProfileReader(), new JsonProviderSettingsReader(),
                new JsonExecutionContextCodec(), credentials, TestImports.CLOCK);
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(planId, null,
                ProviderName.MOCK, null, null, workspace));
        runStorage.loads = 0;
        providerCreates.set(0);
        executionStorage.reset();
        OptIn optIn = new OptIn(ProviderName.MOCK, started.planId(), started.planDigest(),
                EnumSet.of(Operation.TRANSLATE));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn);

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(3);
        assertThat(runStorage.loads).as("context loaded once for the session and once for the final state")
                .isLessThanOrEqualTo(2);
        assertThat(providerCreates.get()).as("provider built once for the session verification").isLessThanOrEqualTo(2);
        assertThat(executionStorage.fullWorkItemScans).as("no full work-item scan after a response").isZero();
        assertThat(executionStorage.pendingWorkItemQueries).isEqualTo(1);
        assertThat(executionStorage.individualWorkItemReads).isEqualTo(3);
    }

    @Test
    void resumeRequiresFreshOptInSkipsCompletedWorkAndProcessesPendingInOrder() throws IOException {
        long twoRows = importAndPlan("resume", row("resume", "r1", "1", null, "Root"),
                row("resume", "r2", "2", "1", "Child"));
        stubSuccess();
        FaultingExecutionStorage storage = new FaultingExecutionStorage(TestMemory.STORAGE);
        RunOrchestrator orchestrator = orchestrator(storage);
        RunOrchestrator.Started started = orchestrator.start(startRequest(twoRows));
        storage.resetCalls();
        storage.beforeCall(4, () -> {
            throw new IllegalStateException("simulated crash before the second pre-dispatch transaction");
        });

        assertThatThrownBy(() -> orchestrator.execute(workspace, started.runId(), optIn(started)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("simulated crash");
        assertThat(server.getAllServeEvents()).hasSize(1);
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId() + ORDER_BY_POSITION))
                .containsExactly("SUCCEEDED", PENDING_STATE);

        storage.clearFaults();
        ResumeService resume = new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, orchestrator);
        assertThatThrownBy(() -> resume.resume(workspace, started.runId(), null))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("opt-in");
        assertThat(server.getAllServeEvents()).hasSize(1);

        RunOrchestrator.ExecutionReport report = resume.resume(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(1);
        assertThat(server.getAllServeEvents()).hasSize(2);
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL))
                .withRequestBody(containing("\"text\":[\"Root\"]")));
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL))
                .withRequestBody(containing("\"text\":[\"Child\"]")));
    }

    @Test
    void resumeDispatchesOnceAfterCrashBeforePreDispatchCommit() throws IOException {
        long planId = singleRowPlan("resume-before-pre");
        stubSuccess();
        FaultingExecutionStorage storage = new FaultingExecutionStorage(TestMemory.STORAGE);
        RunOrchestrator orchestrator = orchestrator(storage);
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));
        storage.resetCalls();
        storage.failCallAfterBody(2);

        assertThatThrownBy(() -> orchestrator.execute(workspace, started.runId(), optIn(started)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("injected");
        assertThat(rows(TRANSLATION_ATTEMPT_COUNT)).containsExactly("0");
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId())).containsExactly(PENDING_STATE);

        storage.clearFaults();
        ResumeService resume = new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, orchestrator);
        RunOrchestrator.ExecutionReport report = resume.resume(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(server.getAllServeEvents()).hasSize(1);
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId())).containsExactly("SUCCEEDED");
    }

    @Test
    void missingCredentialStopsPassWithoutSideEffectsAndResumesOnceAfterCorrection() throws IOException {
        long planId = singleRowPlan("missing-credential");
        stubSuccess();
        credentials = new RecordingCredentials(false);
        RunOrchestrator missing = orchestrator();
        RunOrchestrator.Started started = missing.start(startRequest(planId));

        assertThatThrownBy(() -> missing.execute(workspace, started.runId(), optIn(started)))
                .isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("NO_CREDENTIAL")
                .hasMessageContaining("resume");
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(attemptStates(started.runId())).isEmpty();
        assertThat(rows(ACCOUNTING_EVENT_COUNT)).containsExactly("0");
        assertThat(ledgerBalances()).containsExactly(ZERO_BALANCES);
        assertThat(workItemStates(started.runId())).containsExactly(PENDING_STATE);
        assertThat(runState(started.runId())).isEqualTo(RunState.ACTIVE);

        credentials = new RecordingCredentials(true);
        RunOrchestrator corrected = orchestrator();
        ResumeService resume = new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, corrected);
        RunOrchestrator.ExecutionReport report = resume.resume(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(1);
        assertThat(report.succeeded()).isEqualTo(1);
        assertThat(server.getAllServeEvents()).hasSize(1);
        server.verify(1, postRequestedFor(urlEqualTo(TRANSLATE_URL)));
        assertThat(workItemStates(started.runId())).containsExactly(SUCCEEDED_STATE);
        assertThat(attemptStates(started.runId())).containsExactly(SUCCEEDED_STATE);
        assertThat(ledgerBalances()).containsExactly(SETTLED_500_BALANCES);
        assertThat(candidateCounts(started.runId())).containsExactly("1");
    }

    @Test
    void resumeReconcilesCommittedInFlightAttemptWithoutResending() throws IOException {
        long planId = singleRowPlan("resume-in-flight");
        stubSuccess();
        AtomicBoolean failSend = new AtomicBoolean(true);
        AtomicInteger sendCalls = new AtomicInteger();
        ProviderFactory base = factory();
        ProviderFactory failingFactory = (name, settings) -> {
            TranslationProvider provider = base.create(name, settings);
            if (name != ProviderName.DEEPL) {
                return provider;
            }
            return new FailingProvider(provider, failSend, sendCalls);
        };
        RunOrchestrator orchestrator = new RunOrchestrator(TestMemory.STORAGE, TestMemory.STORAGE,
                TestMemory.STORAGE, failingFactory, new JsonProfileReader(), new JsonProviderSettingsReader(),
                new JsonExecutionContextCodec(), credentials, TestImports.CLOCK);
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));

        assertThatThrownBy(() -> orchestrator.execute(workspace, started.runId(), optIn(started)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("send crashed");
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId())).containsExactly("IN_FLIGHT");
        assertThat(rows("SELECT state FROM translation_attempt WHERE run_id = " + started.runId()))
                .containsExactly("IN_FLIGHT");
        assertThat(rows("SELECT outstanding_minor FROM budget_ledger_projection")).containsExactly("500");

        failSend.set(false);
        ResumeService resume = new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, orchestrator);
        RunOrchestrator.ExecutionReport report = resume.resume(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.UNRESOLVED);
        assertThat(report.dispatched()).isZero();
        assertThat(sendCalls.get()).isEqualTo(1);
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(rows("SELECT state || '|' || failure_kind || '|' || reason FROM translation_attempt WHERE run_id = "
                + started.runId())).containsExactly("UNRESOLVED|AMBIGUOUS|IN_FLIGHT_RECOVERY");
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId())).containsExactly("UNRESOLVED");
        assertThat(rows("SELECT outstanding_minor || '|' || unresolved_minor FROM budget_ledger_projection"))
                .containsExactly("0|500");

        RunOrchestrator.ExecutionReport again = resume.resume(workspace, started.runId(), optIn(started));
        assertThat(again.state()).isEqualTo(RunState.UNRESOLVED);
        assertThat(sendCalls.get()).isEqualTo(1);
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void successfulDeepLWithoutBilledUsageHoldsChargeButPreservesSuccessAndCandidate() throws IOException {
        long planId = singleRowPlan("unbilled");
        server.stubFor(post(urlEqualTo(TRANSLATE_URL)).willReturn(okJson(UNBILLED_RESPONSE)));
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.UNRESOLVED);
        assertThat(workItemStates(started.runId())).containsExactly(SUCCEEDED_STATE);
        assertThat(attemptOutcomes(started.runId())).containsExactly(ATTEMPT_SUCCEEDED);
        assertThat(candidateCounts(started.runId())).containsExactly("1");
        assertThat(ledgerBalances()).containsExactly("0|0|500");
        RunStatusService.Status status = status(started.runId());
        assertThat(status.state()).isEqualTo(RunState.UNRESOLVED);
        assertThat(status.unresolvedCharges()).hasSize(1);
        AttemptRef ref = status.unresolvedCharges().getFirst().attemptRef();
        assertThat(ref).isEqualTo(new AttemptRef(started.runId(), 1, 1, Operation.TRANSLATE));
        assertThat(status.unresolvedCharges().getFirst().amount().text()).isEqualTo("0.000500");

        ReconcileService.Result released = orchestrator.reconcile(workspace, started.runId(),
                new ReconcileService.Request(ref, ReconcileService.Decision.RELEASE, null, "no billed usage"));

        assertThat(released.alreadyApplied()).isFalse();
        assertThat(workItemStates(started.runId())).containsExactly(SUCCEEDED_STATE);
        assertThat(attemptStates(started.runId())).containsExactly(SUCCEEDED_STATE);
        assertThat(candidateCounts(started.runId())).containsExactly("1");
        assertThat(runState(started.runId())).isEqualTo(RunState.COMPLETED);
        assertThat(ledgerBalances()).containsExactly(ZERO_BALANCES);
        assertThat(status(started.runId()).unresolvedCharges()).isEmpty();
        assertThat(status(started.runId()).state()).isEqualTo(RunState.COMPLETED);

        ProviderOutcome.Translated outcome = (ProviderOutcome.Translated) observation.lastOutcome();
        List<String> candidatesBefore = rows(CANDIDATES_SNAPSHOT);
        List<String> accountingBefore = rows(ACCOUNTING_SNAPSHOT);
        List<String> usageBefore = rows(USAGE_SNAPSHOT);
        RunOrchestrator.OutcomeReport replayed = orchestrator.persistOutcome(workspace, ref, outcome);

        assertThat(replayed.alreadyReconciled()).isTrue();
        assertThat(replayed.runState()).isEqualTo(RunState.COMPLETED);
        assertThat(runState(started.runId())).isEqualTo(RunState.COMPLETED);
        assertThat(workItemStates(started.runId())).containsExactly(SUCCEEDED_STATE);
        assertThat(attemptOutcomes(started.runId())).containsExactly(ATTEMPT_SUCCEEDED);
        assertThat(candidateCounts(started.runId())).containsExactly("1");
        assertThat(rows(CANDIDATES_SNAPSHOT)).isEqualTo(candidatesBefore);
        assertThat(rows(ACCOUNTING_SNAPSHOT)).isEqualTo(accountingBefore);
        assertThat(rows(USAGE_SNAPSHOT)).isEqualTo(usageBefore);
        assertThat(ledgerBalances()).containsExactly(ZERO_BALANCES);
        assertThat(status(started.runId()).unresolvedCharges()).isEmpty();

        ReconcileService.Result repeated = orchestrator.reconcile(workspace, started.runId(),
                new ReconcileService.Request(ref, ReconcileService.Decision.RELEASE, null, "repeat release"));
        assertThat(repeated.alreadyApplied()).isTrue();
        assertThatThrownBy(() -> orchestrator.reconcile(workspace, started.runId(),
                new ReconcileService.Request(ref, ReconcileService.Decision.SETTLE, "EUR:0.000500", CONFLICT_REASON)))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining(CONFLICTING_MESSAGE);
    }

    @Test
    void zeroAmountHoldIsUnresolvedAndOwnerReleaseCompletesRun() throws IOException {
        Path zeroProfile = data.resolve("profile-zero.json");
        Files.writeString(zeroProfile, Files.readString(DEEPL_PROFILE)
                .replace("\"perMillion\": \"100\"", "\"perMillion\": \"0\""));
        long planId = importAndPlan(ZERO_HOLD_DATASET, zeroProfile, row(ZERO_HOLD_DATASET, "r1", "1", null, "Sleep"));
        server.stubFor(post(urlEqualTo(TRANSLATE_URL)).willReturn(okJson(UNBILLED_RESPONSE)));
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.UNRESOLVED);
        assertThat(ledgerBalances()).containsExactly(ZERO_BALANCES);
        RunStatusService.Status status = status(started.runId());
        assertThat(status.state()).isEqualTo(RunState.UNRESOLVED);
        assertThat(status.unresolvedCharges()).hasSize(1);
        AttemptRef ref = status.unresolvedCharges().getFirst().attemptRef();
        assertThat(status.unresolvedCharges().getFirst().amount().text()).isEqualTo("0.000000");

        orchestrator.reconcile(workspace, started.runId(),
                new ReconcileService.Request(ref, ReconcileService.Decision.RELEASE, null, "zero hold"));

        assertThat(runState(started.runId())).isEqualTo(RunState.COMPLETED);
        assertThat(status(started.runId()).unresolvedCharges()).isEmpty();
    }

    @Test
    void terminalFailureWithUnknownCostHoldsChargeAndReconcilePreservesOriginalFailure() throws IOException {
        long planId = singleRowPlan("terminal-unknown");
        server.stubFor(post(urlEqualTo(TRANSLATE_URL)).willReturn(
                com.github.tomakehurst.wiremock.client.WireMock.aResponse().withStatus(400)
                        .withBody(BAD_REQUEST_RESPONSE)));
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.UNRESOLVED);
        assertThat(attemptOutcomes(started.runId())).containsExactly(ATTEMPT_REJECTED_400);
        assertThat(workItemOutcomes(started.runId())).containsExactly(WORK_ITEM_REJECTED);
        AttemptRef ref = status(started.runId()).unresolvedCharges().getFirst().attemptRef();

        ReconcileService.Result settled = orchestrator.reconcile(workspace, started.runId(),
                new ReconcileService.Request(ref, ReconcileService.Decision.SETTLE, THREE_HUNDRED_MICRO_EUR, "invoice"));

        assertThat(settled.settledAmount().text()).isEqualTo("0.000300");
        assertThat(attemptOutcomes(started.runId())).containsExactly(ATTEMPT_REJECTED_400);
        assertThat(workItemOutcomes(started.runId())).containsExactly(WORK_ITEM_REJECTED);
        assertThat(candidateCounts(started.runId())).containsExactly("0");
        assertThat(runState(started.runId())).isEqualTo(RunState.COMPLETED);
        assertThat(ledgerBalances()).containsExactly("0|300|0");
        assertThat(status(started.runId()).unresolvedCharges()).isEmpty();

        ReconcileService.Result repeated = orchestrator.reconcile(workspace, started.runId(),
                new ReconcileService.Request(ref, ReconcileService.Decision.SETTLE, THREE_HUNDRED_MICRO_EUR, "repeat"));
        assertThat(repeated.alreadyApplied()).isTrue();
        assertThatThrownBy(() -> orchestrator.reconcile(workspace, started.runId(),
                new ReconcileService.Request(ref, ReconcileService.Decision.RELEASE, null, CONFLICT_REASON)))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining(CONFLICTING_MESSAGE);
    }

    @Test
    void ordinaryAmbiguousOutcomeReconcilesToFailedWithoutTranslation() throws IOException {
        long planId = singleRowPlan("ambiguous-reconcile");
        server.stubFor(post(urlEqualTo(TRANSLATE_URL)).willReturn(
                com.github.tomakehurst.wiremock.client.WireMock.aResponse().withStatus(500)
                        .withBody(BUSY_RESPONSE)));
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));
        orchestrator.execute(workspace, started.runId(), optIn(started));
        AttemptRef ref = new AttemptRef(started.runId(), 1, 1, Operation.TRANSLATE);

        assertThat(attemptOutcomes(started.runId())).containsExactly(ATTEMPT_AMBIGUOUS_500);

        ReconcileService.Result released = orchestrator.reconcile(workspace, started.runId(),
                new ReconcileService.Request(ref, ReconcileService.Decision.RELEASE, null, "confirmed unresolvable"));

        assertThat(released.alreadyApplied()).isFalse();
        assertThat(attemptOutcomes(started.runId())).containsExactly(ATTEMPT_AMBIGUOUS_500_FAILED);
        assertThat(workItemOutcomes(started.runId())).containsExactly(WORK_ITEM_OWNER_RECONCILED);
        assertThat(candidateCounts(started.runId())).containsExactly("0");
        assertThat(runState(started.runId())).isEqualTo(RunState.COMPLETED);
    }

    @Test
    void mockResumeNeedsNoOptInAndSkipsCompletedWork() throws IOException {
        List<String> rows = new ArrayList<>();
        rows.add(row("mock-resume", "root", "1", null, "Root"));
        for (int i = 1; i <= 50; i++) {
            rows.add(row("mock-resume", "r" + i, Integer.toString(i + 1), "1", "Child " + i));
        }
        long planId = importAndPlan("mock-resume", rows.toArray(String[]::new));
        FaultingExecutionStorage storage = new FaultingExecutionStorage(TestMemory.STORAGE);
        RunOrchestrator orchestrator = orchestrator(storage);
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(planId, null,
                ProviderName.MOCK, null, null, workspace));
        storage.resetCalls();
        storage.beforeCall(4, () -> {
            throw new IllegalStateException("simulated crash before second mock pre-dispatch");
        });
        assertThatThrownBy(() -> orchestrator.execute(workspace, started.runId(), null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("simulated crash");
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId() + ORDER_BY_POSITION))
                .containsExactly("SUCCEEDED", PENDING_STATE);

        storage.clearFaults();
        ResumeService resume = new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, orchestrator);
        RunOrchestrator.ExecutionReport report = resume.resume(workspace, started.runId(), null);

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isEqualTo(1);
        assertThat(rows("SELECT count(*) FROM translation_candidate WHERE run_id = " + started.runId()))
                .containsExactly("51");
    }

    @Test
    void interruptedMockAttemptRecoversTerminallyWithoutFinancialHold() throws IOException {
        long planId = singleRowPlan("mock-interrupted");
        stubSuccess();
        AtomicBoolean failSend = new AtomicBoolean(true);
        AtomicInteger sendCalls = new AtomicInteger();
        ProviderFactory base = factory();
        ProviderFactory failingFactory = (name, settings) -> {
            if (name == ProviderName.MOCK) {
                return new FailingProvider(new MockProvider(settings.dispatch()), failSend, sendCalls);
            }
            return base.create(name, settings);
        };
        RunOrchestrator orchestrator = new RunOrchestrator(TestMemory.STORAGE, TestMemory.STORAGE,
                TestMemory.STORAGE, failingFactory, new JsonProfileReader(), new JsonProviderSettingsReader(),
                new JsonExecutionContextCodec(), credentials, TestImports.CLOCK);
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(planId, null,
                ProviderName.MOCK, null, null, workspace));

        assertThatThrownBy(() -> orchestrator.execute(workspace, started.runId(), null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("send crashed");
        assertThat(rows("SELECT state FROM work_item WHERE run_id = " + started.runId())).containsExactly("IN_FLIGHT");
        assertThat(rows("SELECT state FROM translation_attempt WHERE run_id = " + started.runId()))
                .containsExactly("IN_FLIGHT");
        assertThat(rows("SELECT count(*) FROM budget_reservation")).containsExactly("0");

        failSend.set(false);
        ResumeService resume = new ResumeService(TestMemory.mutation(), TestMemory.STORAGE, orchestrator);
        RunOrchestrator.ExecutionReport report = resume.resume(workspace, started.runId(), null);

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(report.dispatched()).isZero();
        assertThat(sendCalls.get()).isEqualTo(1);
        assertThat(rows("SELECT state || '|' || failure_kind || '|' || reason FROM translation_attempt WHERE run_id = "
                + started.runId())).containsExactly("FAILED|AMBIGUOUS|IN_FLIGHT_RECOVERY");
        assertThat(rows("SELECT state || '|' || terminal_reason FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly("FAILED|IN_FLIGHT_RECOVERY");
        assertThat(rows("SELECT count(*) FROM translation_candidate")).containsExactly("0");
        assertThat(rows(ACCOUNTING_EVENT_COUNT)).containsExactly("0");
        assertThat(rows("SELECT state FROM translation_run WHERE run_id = " + started.runId()))
                .containsExactly("COMPLETED");
    }

    @Test
    void deeplRequestRequiringExternalGlossaryIsRefusedWithoutAlteringContext() throws IOException {
        Path input = data.resolve("glossary.jsonl");
        Files.writeString(input, row("glossary", "r1", "1", null, "Sleep") + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "glossary", input, workspace, null, null,
                List.of(ProviderPlans.PERMITTED)));
        ProviderPlans.approve(workspace, "Sleep", "Сон");
        long planId = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec()).create(new PlanRequest("glossary", null, new PlanRequest.Filters(false,
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()),
                        null, false, null, null, null, null, DEEPL_PROFILE, null, workspace)).planId();
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));
        String contextBefore = rows("SELECT context_json || '|' || context_digest FROM translation_run WHERE run_id = "
                + started.runId()).getFirst();

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.dispatched()).isZero();
        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(rows("SELECT state || '|' || terminal_reason FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly("FAILED|GLOSSARY_NOT_VERIFIED");
        assertThat(rows("SELECT count(*) FROM translation_candidate")).containsExactly("0");
        assertThat(rows("SELECT count(*) FROM glossary_resolution")).containsExactly("0");
        assertThat(rows(TRANSLATION_ATTEMPT_COUNT)).containsExactly("0");
        assertThat(rows("SELECT context_json || '|' || context_digest FROM translation_run WHERE run_id = "
                + started.runId())).containsExactly(contextBefore);
    }

    @Test
    void retiredGlossaryEntryBlocksPendingRequestAsStale() throws IOException {
        Path input = data.resolve("glossary-retired.jsonl");
        Files.writeString(input, row("glossary-retired", "r1", "1", null, "Sleep") + "\n");
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", "glossary-retired", input, workspace,
                null, null, List.of(ProviderPlans.PERMITTED)));
        String entryId = ProviderPlans.approve(workspace, "Sleep", "Сон").entryId();
        long planId = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec()).create(new PlanRequest("glossary-retired", null, new PlanRequest.Filters(false,
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()),
                        null, false, null, null, null, null, DEEPL_PROFILE, null, workspace)).planId();
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(startRequest(planId));
        ProviderPlans.retire(workspace, entryId);

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn(started));

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(rows("SELECT state || '|' || terminal_reason FROM work_item WHERE run_id = " + started.runId()))
                .containsExactly("STALE|GLOSSARY_ENTRY_NOT_APPROVED");
        assertThat(rows("SELECT count(*) FROM translation_candidate")).containsExactly("0");
    }

    @Test
    void mockDispatchRecordsMockCandidateWithoutExternalRequest() throws IOException {
        long planId = singleRowPlan("mock");
        RunOrchestrator orchestrator = orchestrator();
        RunOrchestrator.Started started = orchestrator.start(new RunOrchestrator.StartRequest(planId, null,
                ProviderName.MOCK, null, "EUR:1.00", workspace));
        OptIn optIn = new OptIn(ProviderName.MOCK, started.planId(), started.planDigest(),
                EnumSet.of(Operation.TRANSLATE));

        RunOrchestrator.ExecutionReport report = orchestrator.execute(workspace, started.runId(), optIn);

        assertThat(report.state()).isEqualTo(RunState.COMPLETED);
        assertThat(server.getAllServeEvents()).isEmpty();
        assertThat(rows("SELECT origin || '|' || quality || '|' || provider FROM translation_candidate"
                + " WHERE run_id = " + started.runId())).containsExactly("MOCK|MACHINE_TRANSLATED|mock");
        assertThat(rows("SELECT outstanding_minor || '|' || settled_minor || '|' || unresolved_minor"
                + " FROM budget_ledger_projection")).containsExactly(ZERO_BALANCES);
    }

    /** Counts run loads through the run storage. */
    private static final class CountingRunStorage implements RunStorage {

        private final RunStorage delegate;
        private int loads;

        CountingRunStorage(RunStorage delegate) {
            this.delegate = delegate;
        }

        @Override
        public RunRepository openRunForWrite(Path workspace) {
            RunRepository runs = delegate.openRunForWrite(workspace);
            return new RunRepository() {
                @Override
                public int recoverAbandonedWork() {
                    return runs.recoverAbandonedWork();
                }

                @Override
                public long stage(com.github.denrzv.repertorytranslator.domain.execution.Run run,
                        com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext context) {
                    return runs.stage(run, context);
                }

                @Override
                public void writeWorkItems(long runId, List<WorkItem> items) {
                    runs.writeWorkItems(runId, items);
                }

                @Override
                public void publish(long runId) {
                    runs.publish(runId);
                }

                @Override
                public Optional<StoredRun> load(long runId) {
                    loads++;
                    return runs.load(runId);
                }

                @Override
                public void close() {
                    runs.close();
                }
            };
        }
    }

    /** Counts work-item repository calls inside execution transactions. */
    private static final class CountingExecutionStorage implements ExecutionStorage {

        private final ExecutionStorage delegate;
        private int fullWorkItemScans;
        private int pendingWorkItemQueries;
        private int individualWorkItemReads;

        CountingExecutionStorage(ExecutionStorage delegate) {
            this.delegate = delegate;
        }

        void reset() {
            fullWorkItemScans = 0;
            pendingWorkItemQueries = 0;
            individualWorkItemReads = 0;
        }

        @Override
        public <T> T inExecutionTransaction(Path workspace, Transaction<T> work) {
            return delegate.inExecutionTransaction(workspace, tx -> work.run(new ExecutionTransaction() {
                @Override
                public com.github.denrzv.repertorytranslator.application.accounting.ReservationLedger ledger() {
                    return tx.ledger();
                }

                @Override
                public RunTransactionRepository runs() {
                    return new CountingRuns(tx.runs());
                }

                @Override
                public CandidateRepository candidates() {
                    return tx.candidates();
                }
            }));
        }

        private final class CountingRuns implements RunTransactionRepository {

            private final RunTransactionRepository delegate;

            CountingRuns(RunTransactionRepository delegate) {
                this.delegate = delegate;
            }

            @Override
            public void publish(long runId, List<WorkItem> expectedItems) {
                delegate.publish(runId, expectedItems);
            }

            @Override
            public int nextAttemptSequence(long runId, int position, Operation operation) {
                return delegate.nextAttemptSequence(runId, position, operation);
            }

            @Override
            public void insertAttempt(AttemptRef ref, Attempt attempt) {
                delegate.insertAttempt(ref, attempt);
            }

            @Override
            public Optional<StoredAttempt> attempt(AttemptRef ref) {
                return delegate.attempt(ref);
            }

            @Override
            public void recordAttemptOutcome(AttemptRef ref, AttemptOutcome outcome) {
                delegate.recordAttemptOutcome(ref, outcome);
            }

            @Override
            public void reconcileAttempt(AttemptRef ref) {
                delegate.reconcileAttempt(ref);
            }

            @Override
            public void transitionWorkItem(long runId, int position, WorkItemState expectedFrom, WorkItemState to,
                    String terminalReason) {
                delegate.transitionWorkItem(runId, position, expectedFrom, to, terminalReason);
            }

            @Override
            public List<WorkItem> workItems(long runId) {
                fullWorkItemScans++;
                return delegate.workItems(runId);
            }

            @Override
            public Optional<WorkItem> workItem(long runId, int position) {
                individualWorkItemReads++;
                return delegate.workItem(runId, position);
            }

            @Override
            public List<WorkItem> pendingDispatchWorkItems(long runId) {
                pendingWorkItemQueries++;
                return delegate.pendingDispatchWorkItems(runId);
            }

            @Override
            public List<WorkItem> pendingWorkItems(long runId) {
                pendingWorkItemQueries++;
                return delegate.pendingWorkItems(runId);
            }

            @Override
            public List<AttemptRef> inFlightAttempts(long runId) {
                return delegate.inFlightAttempts(runId);
            }

            @Override
            public boolean hasUnresolvedWorkItem(long runId) {
                return delegate.hasUnresolvedWorkItem(runId);
            }

            @Override
            public boolean hasOutstandingHold(long runId) {
                return delegate.hasOutstandingHold(runId);
            }

            @Override
            public RunState runState(long runId) {
                return delegate.runState(runId);
            }

            @Override
            public boolean hasNonTerminalWorkItem(long runId) {
                return delegate.hasNonTerminalWorkItem(runId);
            }

            @Override
            public void updateRunState(long runId, RunState state) {
                delegate.updateRunState(runId, state);
            }

            @Override
            public long snapshotId(String snapshotRef) {
                return delegate.snapshotId(snapshotRef);
            }
        }
    }

    private static final class Observation {

        private final List<String> statesAtSend = new java.util.ArrayList<>();
        private final List<String> reserveEventsAtSend = new java.util.ArrayList<>();
        private ProviderOutcome lastOutcome;

        List<String> statesAtSend() {
            return statesAtSend;
        }

        List<String> reserveEventsAtSend() {
            return reserveEventsAtSend;
        }

        ProviderOutcome lastOutcome() {
            return lastOutcome;
        }
    }

    /** Delegates to a real provider, counting sends and optionally crashing before the network is touched. */
    private static final class FailingProvider implements TranslationProvider {

        private final TranslationProvider delegate;
        private final AtomicBoolean fail;
        private final AtomicInteger sends;

        FailingProvider(TranslationProvider delegate, AtomicBoolean fail, AtomicInteger sends) {
            this.delegate = delegate;
            this.fail = fail;
            this.sends = sends;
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
            sends.incrementAndGet();
            if (fail.get()) {
                throw new IllegalStateException("send crashed before the network call");
            }
            return delegate.send(prepared, permit);
        }
    }

    /** Counts HTTP requests and records committed database state at send time. */
    private static final class ObservingProvider implements TranslationProvider {

        private final TranslationProvider delegate;
        private final Path workspace;
        private final Observation observation;

        ObservingProvider(TranslationProvider delegate, Path workspace, Observation observation) {
            this.delegate = delegate;
            this.workspace = workspace;
            this.observation = observation;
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
            observation.statesAtSend.add(TestImports.rowsUnchecked(workspace,
                    "SELECT (SELECT state FROM work_item ORDER BY position LIMIT 1) || '|' ||"
                            + " (SELECT state FROM translation_attempt ORDER BY position, sequence LIMIT 1)")
                    .getFirst());
            observation.reserveEventsAtSend.add(TestImports.rowsUnchecked(workspace,
                    "SELECT count(*) FROM accounting_event WHERE kind = 'RESERVE'").getFirst());
            observation.lastOutcome = delegate.send(prepared, permit);
            return observation.lastOutcome;
        }
    }

    /** Injects a rollback-inducing failure or a staged-state corruption into an execution transaction. */
    private static final class FaultingExecutionStorage implements ExecutionStorage {

        private final ExecutionStorage delegate;
        private int failCall = -1;
        private int beforeCall = -1;
        private Runnable beforeAction;
        private int calls;

        FaultingExecutionStorage(ExecutionStorage delegate) {
            this.delegate = delegate;
        }

        void failCallAfterBody(int call) {
            this.failCall = call;
        }

        void beforeCall(int call, Runnable action) {
            this.beforeCall = call;
            this.beforeAction = action;
        }

        void clearFaults() {
            failCall = -1;
            beforeCall = -1;
            beforeAction = null;
        }

        void resetCalls() {
            calls = 0;
        }

        @Override
        public <T> T inExecutionTransaction(Path workspace, Transaction<T> work) {
            int call = ++calls;
            if (call == beforeCall && beforeAction != null) {
                beforeAction.run();
            }
            return delegate.inExecutionTransaction(workspace, transaction -> {
                T result = work.run(transaction);
                if (call == failCall) {
                    throw new IllegalStateException("injected failure after transaction body");
                }
                return result;
            });
        }
    }
}
