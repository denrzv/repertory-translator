package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.accounting.AttemptAccounting;
import com.github.denrzv.repertorytranslator.application.accounting.ReservationFactory;
import com.github.denrzv.repertorytranslator.application.accounting.UsageReconciler;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.planning.ProfileReader;
import com.github.denrzv.repertorytranslator.application.provider.AuthorizationRequest;
import com.github.denrzv.repertorytranslator.application.provider.CredentialSource;
import com.github.denrzv.repertorytranslator.application.provider.DispatchGate;
import com.github.denrzv.repertorytranslator.application.provider.DispatchPlan;
import com.github.denrzv.repertorytranslator.application.provider.DispatchService;
import com.github.denrzv.repertorytranslator.application.provider.PermitRegistry;
import com.github.denrzv.repertorytranslator.application.provider.PlanContextLoader;
import com.github.denrzv.repertorytranslator.application.provider.PlanDispatchContext;
import com.github.denrzv.repertorytranslator.application.provider.ProviderBinding;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.ProviderQueries;
import com.github.denrzv.repertorytranslator.application.provider.ProviderSettingsReader;
import com.github.denrzv.repertorytranslator.application.provider.ProviderStorage;
import com.github.denrzv.repertorytranslator.application.provider.ReservationEstimate;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.application.provider.WorkspacePlanContexts;
import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.estimate.RoleName;
import com.github.denrzv.repertorytranslator.domain.execution.ActiveSelection;
import com.github.denrzv.repertorytranslator.domain.execution.Attempt;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptState;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateOrigin;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateQuality;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent.PlanItem;
import com.github.denrzv.repertorytranslator.domain.execution.Run;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.TranslationCandidate;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.provider.Authorized;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Starts runs and drives the two atomic checkpoint transactions of each external operation (execute-translation-runs,
 * design D5 and D15). A run is staged in short batches, then verified complete work-item membership and publication
 * with the initial budget reservation commit together. Each attempt commits its reservation, {@code IN_FLIGHT}
 * attempt and work-item transition in a pre-dispatch transaction strictly before any HTTP byte; its outcome,
 * usage, accounting reconciliation, candidates, selection history and outcome-driven state commit together in a
 * post-response transaction. No database transaction stays open across HTTP. Retries, concurrency, resume and
 * glossary orchestration belong to later groups.
 */
public final class RunOrchestrator {

    public static final String RETRY_POLICY_IDENTITY = "retry-v1";
    public static final int DEFAULT_CONCURRENCY = 4;
    public static final int DEFAULT_MAX_ATTEMPTS = 3;

    /** The options of {@code run start}; {@code expectedPlanDigest} and {@code budget} may be null. */
    public record StartRequest(long planId, String expectedPlanDigest, ProviderName provider,
            ProviderSettingsFile settings, int concurrency, int maxAttempts, String budget, Path workspace) {

        public StartRequest {
            if (planId < 1) {
                throw new InvalidRequest("plan ID must be at least 1");
            }
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(workspace, "workspace");
        }

        public StartRequest(long planId, String expectedPlanDigest, ProviderName provider,
                ProviderSettingsFile settings, String budget, Path workspace) {
            this(planId, expectedPlanDigest, provider, settings, DEFAULT_CONCURRENCY, DEFAULT_MAX_ATTEMPTS, budget,
                    workspace);
        }
    }

    /** What run start created. */
    public record Started(long runId, long planId, String planDigest, RunState state, String reservationId,
            int workItemCount, int scheduledPlanItems) {
    }

    /** The outcome of persisting one response. */
    public record OutcomeReport(AttemptRef attemptRef, AttemptState attemptState, WorkItemState workItemState,
            UsageReconciler.Action accountingAction, boolean alreadyReconciled, RunState runState) {
    }

    /** What one execute pass did; it processes currently pending DISPATCH items in plan order. */
    public record ExecutionReport(long runId, RunState state, int dispatched, int succeeded, int failed,
            int unresolved, List<OutcomeReport> outcomes) {

        public ExecutionReport {
            outcomes = List.copyOf(outcomes);
        }
    }

    private record Verified(long runId, Path workspace, ExecutionContextContent content, DispatchPlan plan, Run run,
            ProviderSettingsFile settings, TranslationProvider provider) {
    }

    private record PreDispatch(AttemptRef ref, DispatchGate gate, Authorized authorized) {
    }

    private record Dispatched(AttemptRef ref, ProviderOutcome outcome) {
    }

    private record OutcomeDecision(AttemptState attemptState, WorkItemState workItemState, FailureKind failureKind,
            String attemptReason, String terminalReason) {
    }

    private static final class GateRefused extends RuntimeException {

        private static final long serialVersionUID = 1L;
        private final transient GateRefusal refusal;

        GateRefused(GateRefusal refusal) {
            super(refusal.reasons().toString(), null, false, false);
            this.refusal = refusal;
        }

        GateRefusal refusal() {
            return refusal;
        }
    }

    private final ExecutionStorage storage;
    private final RunStorage runStorage;
    private final ProviderStorage providerStorage;
    private final ProviderFactory providerFactory;
    private final ProfileReader profiles;
    private final ProviderSettingsReader settingsReader;
    private final CredentialSource credentials;
    private final Clock clock;
    private final PermitRegistry permits;
    private final ReservationFactory reservations = new ReservationFactory();
    private final ExecutionContextBuilder builder;
    private final ExecutionContextVerifier verifier;
    private final PlanContextLoader planContexts;
    private final UsageReconciler usageReconciler;

    public RunOrchestrator(ExecutionStorage storage, RunStorage runStorage, ProviderStorage providerStorage,
            ProviderFactory providerFactory, ProfileReader profiles, ProviderSettingsReader settingsReader,
            ExecutionContextCodec codec, CredentialSource credentials, Clock clock) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.runStorage = Objects.requireNonNull(runStorage, "runStorage");
        this.providerStorage = Objects.requireNonNull(providerStorage, "providerStorage");
        this.providerFactory = Objects.requireNonNull(providerFactory, "providerFactory");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.settingsReader = Objects.requireNonNull(settingsReader, "settingsReader");
        this.credentials = Objects.requireNonNull(credentials, "credentials");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.permits = new PermitRegistry(this.clock);
        this.builder = new ExecutionContextBuilder(providerFactory, profiles, settingsReader, codec);
        this.verifier = new ExecutionContextVerifier(codec, settingsReader, profiles, providerFactory);
        this.planContexts = new PlanContextLoader(profiles);
        this.usageReconciler = new UsageReconciler(clock, profiles, settingsReader);
    }

    /** Validates the plan, builds the immutable context, stages work items and publishes run and reservation. */
    public Started start(StartRequest request) {
        Objects.requireNonNull(request, "request");
        Money budget = request.budget() == null ? null : reservations.parseBudget(request.budget());
        ExecutionContextBuilder.Build build;
        ExecutionContextContent content;
        try (ProviderQueries queries = providerStorage.openProviderForRead(request.workspace())) {
            build = builder.build(queries, new ExecutionContextBuilder.Request(request.planId(),
                    request.expectedPlanDigest(), request.provider(), request.settings()));
            content = build.content();
            requireDispatchable(queries, content);
        }
        Run run = new Run(content.planId(), content.planDigest(), request.provider(), build.settingsJson(),
                build.settingsFingerprint(), build.contractVersion(), request.concurrency(), request.maxAttempts(),
                RETRY_POLICY_IDENTITY, content.memoryRevision(), content.glossaryVersion(), build.profileDigest(),
                RunState.ACTIVE);
        WorkItemDeriver.Derived derived = WorkItemDeriver.derive(content);
        long runId = stage(request.workspace(), run, build, derived.items());
        String reservationId = budget != null && !content.memoryOnly() ? reservationId(runId) : null;
        storage.inExecutionTransaction(request.workspace(), transaction -> {
            transaction.runs().publish(runId, derived.items());
            if (reservationId != null) {
                transaction.ledger().create(reservationId, new BudgetReservation.Scope(content.planId(),
                        content.planDigest(), request.provider(), Operation.TRANSLATE), budget);
            }
            return null;
        });
        return new Started(runId, content.planId(), content.planDigest(), RunState.ACTIVE, reservationId,
                derived.items().size(), derived.accounting().scheduledPlanItems());
    }

    private void requireDispatchable(ProviderQueries queries, ExecutionContextContent content) {
        if (content.memoryOnly()) {
            return;
        }
        PlanDispatchContext current = planContexts.load(queries, content.planId())
                .orElseThrow(() -> new InvalidRequest("unknown plan " + content.planId()));
        List<String> reasons = new ArrayList<>();
        for (Refusal refusal : current.planProblems()) {
            if (refusal.reason() != RefusalReason.MEMORY_ONLY) {
                reasons.add(refusal.detail() == null ? refusal.reason().name() : refusal.detail());
            }
        }
        for (PlanItem item : content.planItems()) {
            if (item.route() == Route.PROVIDER && !DispatchEligibility.ELIGIBLE.equals(item.remoteTranslation())) {
                String reason = DispatchEligibility.reason(item.remoteTranslation());
                reasons.add(reason == null ? item.remoteTranslation() : reason);
            }
        }
        if (!reasons.isEmpty()) {
            throw new InputRejected("the plan is not dispatchable: " + String.join(", ", reasons));
        }
    }

    private long stage(Path workspace, Run run, ExecutionContextBuilder.Build build, List<WorkItem> items) {
        try (RunRepository runs = runStorage.openRunForWrite(workspace)) {
            long runId = runs.stage(run, build.context());
            for (int from = 0; from < items.size(); from += RunRepository.BATCH_SIZE) {
                int to = Math.min(from + RunRepository.BATCH_SIZE, items.size());
                runs.writeWorkItems(runId, items.subList(from, to));
            }
            return runId;
        }
    }

    /** Processes the run's pending DISPATCH work items in plan order, one operation at a time. */
    public ExecutionReport execute(Path workspace, long runId, OptIn optIn) {
        Verified verified = loadVerified(workspace, runId);
        List<WorkItem> workItems = storage.inExecutionTransaction(workspace, tx -> tx.runs().workItems(runId));
        List<OutcomeReport> outcomes = new ArrayList<>();
        for (WorkItem workItem : workItems) {
            if (workItem.kind() == WorkItemKind.DISPATCH && workItem.state() == WorkItemState.PENDING) {
                Optional<Dispatched> dispatched = dispatchOne(verified, workItem, optIn);
                if (dispatched.isPresent()) {
                    outcomes.add(persistOutcome(workspace, dispatched.get().ref(), dispatched.get().outcome()));
                }
            }
        }
        RunState state = readRun(workspace, runId).state();
        return report(runId, state, outcomes);
    }

    private Optional<Dispatched> dispatchOne(Verified verified, WorkItem workItem, OptIn optIn) {
        ExecutionContextContent content = verified.content();
        ProviderRequest request = content.request(workItem.targetId())
                .orElseThrow(() -> new IllegalStateException("published work item names an unknown request "
                        + workItem.targetId()));
        PreparedRequest prepared = verified.provider().prepare(request, null);
        if (verified.provider().settings().provider() == ProviderName.MOCK) {
            return dispatchMock(verified, workItem, request, prepared);
        }
        ReservationEstimate.Result estimated = estimate(verified, prepared);
        if (estimated.estimate() == null) {
            recordRefusal(verified, workItem, reasons(estimated.refusals()));
            return Optional.empty();
        }
        return dispatchBillable(verified, workItem, request, prepared, estimated.estimate(), optIn);
    }

    private ReservationEstimate.Result estimate(Verified verified, PreparedRequest prepared) {
        if (verified.plan().profileJson() == null) {
            return new ReservationEstimate.Result(null, List.of(Refusal.of(RefusalReason.COST_UNKNOWN)));
        }
        EstimateProfile profile = profiles.parse(verified.plan().profileJson()).profile();
        EstimateProfile.Role role = profile.role(RoleName.TRANSLATION);
        return ReservationEstimate.of(role, verified.provider().settings(), prepared);
    }

    private Optional<Dispatched> dispatchBillable(Verified verified, WorkItem workItem, ProviderRequest request,
            PreparedRequest prepared, ReservationEstimate estimate, OptIn optIn) {
        String reservationId = reservationId(verified.runId());
        PreDispatch pre;
        try {
            pre = storage.inExecutionTransaction(verified.workspace(), tx -> preDispatchBillable(tx, verified, workItem,
                    request, prepared, estimate, optIn, reservationId));
        } catch (GateRefused refused) {
            recordRefusal(verified, workItem, reasons(refused.refusal().refusals()));
            return Optional.empty();
        }
        DispatchService service = new DispatchService(pre.gate(), permits, clock);
        ProviderOutcome outcome = service.translate(pre.authorized(), verified.provider());
        return Optional.of(new Dispatched(pre.ref(), outcome));
    }

    private PreDispatch preDispatchBillable(ExecutionTransaction tx, Verified verified, WorkItem workItem,
            ProviderRequest request, PreparedRequest prepared, ReservationEstimate estimate, OptIn optIn,
            String reservationId) {
        long runId = verified.runId();
        int sequence = tx.runs().nextAttemptSequence(runId, workItem.position(), Operation.TRANSLATE);
        AttemptRef ref = new AttemptRef(runId, workItem.position(), sequence, Operation.TRANSLATE);
        Attempt attempt = new Attempt(sequence, AttemptState.IN_FLIGHT, Operation.TRANSLATE, request.requestId(),
                reservationId, estimate.amount(), null, null, BillingCertainty.UNKNOWN, 0, null, null, null,
                verified.provider().contract().contractVersion(), verified.provider().settingsFingerprint(),
                prepared.payloadDigest());
        tx.runs().insertAttempt(ref, attempt);
        tx.runs().transitionWorkItem(runId, workItem.position(), WorkItemState.PENDING, WorkItemState.IN_FLIGHT,
                null);
        DispatchGate gate = gate(tx, verified, ref);
        DispatchGate.Decision decision = gate.authorize(new AuthorizationRequest(verified.content().planId(),
                verified.content().planDigest(), Operation.TRANSLATE, request.requestId(), optIn, reservationId,
                prepared, null, null));
        if (!decision.issued()) {
            throw new GateRefused(decision.refusal());
        }
        return new PreDispatch(ref, gate, decision.authorized());
    }

    private DispatchGate gate(ExecutionTransaction tx, Verified verified, AttemptRef ref) {
        return new DispatchGate(verified.content(),
                new WorkspacePlanContexts(providerStorage, planContexts, verified.workspace()),
                new ProviderBinding(verified.provider(), null), credentials,
                new AttemptReservationLedger(tx.ledger(), ref), permits, clock, verified.settings().dispatch());
    }

    private Optional<Dispatched> dispatchMock(Verified verified, WorkItem workItem, ProviderRequest request,
            PreparedRequest prepared) {
        long runId = verified.runId();
        AttemptRef ref = storage.inExecutionTransaction(verified.workspace(), tx -> {
            int sequence = tx.runs().nextAttemptSequence(runId, workItem.position(), Operation.TRANSLATE);
            AttemptRef attemptRef = new AttemptRef(runId, workItem.position(), sequence, Operation.TRANSLATE);
            Attempt attempt = new Attempt(sequence, AttemptState.IN_FLIGHT, Operation.TRANSLATE, request.requestId(),
                    null, null, null, null, BillingCertainty.UNKNOWN, 0, null, null, null,
                    verified.provider().contract().contractVersion(), verified.provider().settingsFingerprint(),
                    prepared.payloadDigest());
            tx.runs().insertAttempt(attemptRef, attempt);
            tx.runs().transitionWorkItem(runId, workItem.position(), WorkItemState.PENDING,
                    WorkItemState.IN_FLIGHT, null);
            return attemptRef;
        });
        ProviderOutcome outcome = verified.provider().send(prepared, null);
        return Optional.of(new Dispatched(ref, outcome));
    }

    private void recordRefusal(Verified verified, WorkItem workItem, String reason) {
        storage.inExecutionTransaction(verified.workspace(), tx -> {
            tx.runs().transitionWorkItem(verified.runId(), workItem.position(), WorkItemState.PENDING,
                    WorkItemState.FAILED, reason);
            updateRunState(tx, verified.runId(), reservationId(verified.runId()));
            return null;
        });
    }

    private RunState updateRunState(ExecutionTransaction tx, long runId, String reservationId) {
        RunState state = computeRunState(tx, runId, reservationId);
        tx.runs().updateRunState(runId, state);
        return state;
    }

    private RunState computeRunState(ExecutionTransaction tx, long runId, String reservationId) {
        List<WorkItem> items = tx.runs().workItems(runId);
        boolean unresolved = items.stream().anyMatch(item -> item.state() == WorkItemState.UNRESOLVED)
                || hasUnresolvedCharge(tx, reservationId);
        if (unresolved) {
            return RunState.UNRESOLVED;
        }
        return items.stream().allMatch(item -> isTerminal(item.state())) ? RunState.COMPLETED : RunState.ACTIVE;
    }

    private static boolean hasUnresolvedCharge(ExecutionTransaction tx, String reservationId) {
        if (reservationId == null) {
            return false;
        }
        return tx.ledger().balances(reservationId)
                .map(view -> view.unresolved().amount().signum() > 0).orElse(false);
    }

    private static boolean isTerminal(WorkItemState state) {
        return state == WorkItemState.SUCCEEDED || state == WorkItemState.FAILED || state == WorkItemState.STALE;
    }

    /**
     * Persists one response atomically: outcome, usage, accounting reconciliation, immutable candidate(s), selection
     * history, work-item transition and run state. An identical replay is idempotent; a conflicting outcome,
     * candidate or selection is refused and changes nothing.
     */
    public OutcomeReport persistOutcome(Path workspace, AttemptRef ref, ProviderOutcome outcome) {
        Objects.requireNonNull(ref, "ref");
        Objects.requireNonNull(outcome, "outcome");
        Verified verified = loadVerified(workspace, ref.runId());
        return storage.inExecutionTransaction(workspace, tx -> persistInTransaction(tx, verified, ref, outcome));
    }

    private OutcomeReport persistInTransaction(ExecutionTransaction tx, Verified verified, AttemptRef ref,
            ProviderOutcome outcome) {
        long runId = verified.runId();
        RunTransactionRepository.StoredAttempt attempt = tx.runs().attempt(ref)
                .orElseThrow(() -> new IllegalArgumentException("unknown attempt " + ref));
        WorkItem workItem = tx.runs().workItems(runId).stream()
                .filter(item -> item.position() == ref.workItemPosition()).findFirst()
                .orElseThrow(() -> new IllegalStateException("attempt names an unknown work item " + ref));
        UsageReconciler.Result reconciled = usageReconciler.reconcile(tx.ledger(),
                new UsageReconciler.Request(ref, reservedEstimate(tx, verified, ref), outcome));
        OutcomeDecision decision = classify(outcome);
        tx.runs().recordAttemptOutcome(ref, attemptOutcome(decision, outcome));
        if (outcome instanceof ProviderOutcome.Translated translated) {
            persistCandidates(tx, verified, ref, attempt, workItem, translated);
        }
        tx.runs().transitionWorkItem(runId, ref.workItemPosition(), WorkItemState.IN_FLIGHT,
                decision.workItemState(), decision.terminalReason());
        RunState state = updateRunState(tx, runId, reservationId(runId));
        return new OutcomeReport(ref, decision.attemptState(), decision.workItemState(), reconciled.action(),
                reconciled.alreadyReconciled(), state);
    }

    private Money reservedEstimate(ExecutionTransaction tx, Verified verified, AttemptRef ref) {
        if (verified.run().provider() != ProviderName.MOCK) {
            AttemptAccounting accounting = tx.ledger().accounting(ref);
            if (accounting.reservedAmount() == null) {
                throw new IllegalStateException("a billable attempt has no reserved estimate binding " + ref);
            }
            return accounting.reservedAmount();
        }
        String currency = tx.ledger().balances(reservationId(ref.runId()))
                .map(view -> view.budget().currency()).orElse("USD");
        return MoneyRules.exactAmount("0", currency);
    }

    private static OutcomeDecision classify(ProviderOutcome outcome) {
        if (outcome instanceof ProviderOutcome.Translated) {
            return new OutcomeDecision(AttemptState.SUCCEEDED, WorkItemState.SUCCEEDED, null, null, null);
        }
        ProviderOutcome.Failed failed = (ProviderOutcome.Failed) outcome;
        if (failed.kind() == FailureKind.AMBIGUOUS) {
            return new OutcomeDecision(AttemptState.UNRESOLVED, WorkItemState.UNRESOLVED, FailureKind.AMBIGUOUS,
                    failed.reason(), failed.reason());
        }
        String terminal = failed.kind() == FailureKind.NOT_SENT ? failed.reason() : failed.kind().name();
        return new OutcomeDecision(AttemptState.FAILED, WorkItemState.FAILED, failed.kind(), failed.reason(),
                terminal);
    }

    private static RunTransactionRepository.AttemptOutcome attemptOutcome(OutcomeDecision decision,
            ProviderOutcome outcome) {
        String providerRequestId = outcome.usage() == null ? null : outcome.usage().providerRequestId();
        String traceId = outcome.usage() == null ? null : outcome.usage().traceId();
        return new RunTransactionRepository.AttemptOutcome(decision.attemptState(), decision.failureKind(),
                decision.attemptReason(), outcome.billingCertainty(), null, providerRequestId, traceId);
    }

    private void persistCandidates(ExecutionTransaction tx, Verified verified, AttemptRef ref,
            RunTransactionRepository.StoredAttempt attempt, WorkItem workItem,
            ProviderOutcome.Translated translated) {
        ExecutionContextContent content = verified.content();
        ProviderRequest request = content.request(attempt.requestId())
                .orElseThrow(() -> new IllegalStateException("persisted candidate request is not in the context"));
        long snapshotId = tx.runs().snapshotId(content.snapshotRef());
        for (RequestItem item : request.items()) {
            String targetText = translated.translations().get(item.effectiveInputId());
            if (targetText == null) {
                throw new IllegalStateException("a successful outcome lacks a translation for an effective input");
            }
            for (int position : item.planPositions()) {
                PlanItem planItem = content.planItem(position).orElseThrow(
                        () -> new IllegalStateException("request maps to an unknown plan item " + position));
                persistCandidate(tx, verified, ref, attempt, workItem, planItem, snapshotId, targetText);
            }
        }
    }

    private void persistCandidate(ExecutionTransaction tx, Verified verified, AttemptRef ref,
            RunTransactionRepository.StoredAttempt attempt, WorkItem workItem, PlanItem planItem, long snapshotId,
            String targetText) {
        RowKey rowKey = new RowKey(planItem.rowKey());
        TranslationCandidate candidate = new TranslationCandidate(verified.run().planId(),
                verified.run().planDigest(), ref.runId(), workItem.position(), origin(verified), ref.sequence(),
                attempt.requestId(), verified.run().provider(), attempt.contractVersion(),
                attempt.settingsFingerprint(), modelType(verified.provider().settings()),
                planItem.effectiveInputId(), planItem.unit().unitId(), snapshotId, rowKey, targetText,
                CandidateQuality.MACHINE_TRANSLATED, clock.instant(), List.of());
        long candidateId = tx.candidates().add(candidate);
        long sequence = tx.candidates().nextSelectionSequence(snapshotId, rowKey,
                planItem.unit().targetLanguage());
        tx.candidates().select(new ActiveSelection(snapshotId, rowKey, planItem.unit().targetLanguage(), sequence,
                candidateId, ref.runId(), clock.instant()));
    }

    private static CandidateOrigin origin(Verified verified) {
        return verified.run().provider() == ProviderName.MOCK ? CandidateOrigin.MOCK : CandidateOrigin.PROVIDER;
    }

    private static String modelType(ProviderSettings settings) {
        return switch (settings) {
            case DeepLSettings deepl -> deepl.modelType();
            case OpenAiSettings openai -> openai.model();
            default -> "mock-v1";
        };
    }

    private Verified loadVerified(Path workspace, long runId) {
        RunRepository.StoredRun storedRun;
        try (RunRepository runs = runStorage.openRunForWrite(workspace)) {
            storedRun = runs.load(runId).orElseThrow(() -> new InvalidRequest("unknown run " + runId));
        }
        Run stored = storedRun.run();
        ExecutionContextContent content;
        DispatchPlan plan;
        try (ProviderQueries queries = providerStorage.openProviderForRead(workspace)) {
            plan = queries.dispatchPlan(stored.planId())
                    .orElseThrow(() -> new InvalidRequest("unknown plan " + stored.planId()));
            content = verifier.verify(stored, storedRun.context(), plan);
        }
        ProviderSettingsFile settings = settingsReader.parse(stored.settingsJson());
        TranslationProvider provider = providerFactory.create(stored.provider(), settings);
        return new Verified(runId, workspace, content, plan, stored, settings, provider);
    }

    private Run readRun(Path workspace, long runId) {
        try (RunRepository runs = runStorage.openRunForWrite(workspace)) {
            return runs.load(runId).orElseThrow(() -> new InvalidRequest("unknown run " + runId)).run();
        }
    }

    private static String reasons(List<Refusal> refusals) {
        String joined = refusals.stream().map(refusal -> refusal.reason().name()).distinct()
                .collect(Collectors.joining(","));
        return joined.isEmpty() ? "UNKNOWN_REFUSAL" : joined;
    }

    private static String reservationId(long runId) {
        return "run-" + runId;
    }

    private static ExecutionReport report(long runId, RunState state, List<OutcomeReport> outcomes) {
        int succeeded = (int) outcomes.stream().filter(o -> o.attemptState() == AttemptState.SUCCEEDED).count();
        int failed = (int) outcomes.stream().filter(o -> o.attemptState() == AttemptState.FAILED).count();
        int unresolved = (int) outcomes.stream().filter(o -> o.attemptState() == AttemptState.UNRESOLVED).count();
        return new ExecutionReport(runId, state, outcomes.size(), succeeded, failed, unresolved, outcomes);
    }
}
