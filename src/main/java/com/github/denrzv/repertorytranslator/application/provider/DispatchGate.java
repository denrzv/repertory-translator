package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;
import com.github.denrzv.repertorytranslator.domain.provider.Authorized;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The fail-closed dispatch gate (design D9). It derives every payload itself from the stored plan or the immutable
 * execution context, evaluates the conditions from current workspace reads, consumes the reservation last and only
 * when nothing else fails, and registers each permit it issues for single use. It is the only creator of
 * {@link DispatchPermit} and {@link Authorized}.
 */
public final class DispatchGate {

    /** The outcome of an authorization: exactly one of {@code authorized} and {@code refusal} is set. */
    public record Decision(Authorized authorized, GateRefusal refusal) {

        public boolean issued() {
            return authorized != null;
        }
    }

    private final ExecutionContextContent executionContext;
    private final PlanContextSource contexts;
    private final ProviderBinding binding;
    private final CredentialSource credentials;
    private final ReservationLedger ledger;
    private final PermitRegistry registry;
    private final Clock clock;
    private final DispatchSettings dispatch;

    public DispatchGate(PlanContextSource contexts, ProviderBinding binding, CredentialSource credentials,
            ReservationLedger ledger, PermitRegistry registry, Clock clock, DispatchSettings dispatch) {
        this(null, contexts, binding, credentials, ledger, registry, clock, dispatch);
    }

    /**
     * An execution-context gate: requests come from the immutable context built once, and current authorization
     * evaluates only the request's own items, transmitted hints and glossary entries.
     */
    public DispatchGate(ExecutionContextContent executionContext, PlanContextSource contexts, ProviderBinding binding,
            CredentialSource credentials, ReservationLedger ledger, PermitRegistry registry, Clock clock,
            DispatchSettings dispatch) {
        this.executionContext = executionContext;
        this.contexts = Objects.requireNonNull(contexts, "contexts");
        this.binding = Objects.requireNonNull(binding, "binding");
        this.credentials = Objects.requireNonNull(credentials, "credentials");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.dispatch = Objects.requireNonNull(dispatch, "dispatch");
    }

    public ProviderName provider() {
        return binding.translation().settings().provider();
    }

    public Decision authorize(AuthorizationRequest request) {
        Objects.requireNonNull(request, "request");
        if (executionContext != null) {
            return authorizeFromExecutionContext(request);
        }
        Optional<PlanDispatchContext> loaded = contexts.load(request.planId());
        if (loaded.isEmpty()) {
            return refuse(List.of(new Refusal(RefusalReason.UNKNOWN_PLAN, "plan " + request.planId())));
        }
        PlanDispatchContext context = loaded.get();
        Optional<ProviderRequest> built = new RequestBuilder(binding.translation()).build(context)
                .request(request.requestId());
        return decide(context, request, built);
    }

    private Decision authorizeFromExecutionContext(AuthorizationRequest request) {
        if (request.planId() != executionContext.planId()) {
            return refuse(List.of(new Refusal(RefusalReason.UNKNOWN_PLAN, "plan " + request.planId())));
        }
        Optional<ProviderRequest> built = executionContext.request(request.requestId());
        List<Integer> positions = built.map(DispatchGate::positions).orElse(List.of());
        Optional<PlanDispatchContext> loaded = contexts.load(executionContext.planId(), positions);
        if (loaded.isEmpty()) {
            return refuse(List.of(new Refusal(RefusalReason.UNKNOWN_PLAN, "plan " + request.planId())));
        }
        PlanDispatchContext context = loaded.get();
        if (!context.plan().planDigest().equals(executionContext.planDigest())) {
            return refuse(List.of(new Refusal(RefusalReason.PLAN_DIGEST_MISMATCH, "execution context plan")));
        }
        return decide(context, request, built);
    }

    private Decision decide(PlanDispatchContext context, AuthorizationRequest request,
            Optional<ProviderRequest> built) {
        List<Refusal> refusals = new ArrayList<>();
        if (!context.plan().planDigest().equals(request.expectedPlanDigest())) {
            refusals.add(Refusal.of(RefusalReason.PLAN_DIGEST_MISMATCH));
        }
        ProviderRequest providerRequest = built.orElse(null);
        if (providerRequest == null) {
            refusals.add(Refusal.of(RefusalReason.UNKNOWN_REQUEST));
        }
        PreparedRequest prepared = providerRequest == null ? null : prepare(request, providerRequest, refusals);
        checkPrepared(request, prepared, refusals);
        refusals.addAll(conditions(context, request.operation(), request.optIn(), providerRequest));
        ReservationEstimate estimate = estimate(context, request.operation(), prepared, refusals);
        reserve(context, request, estimate, refusals);
        if (!refusals.isEmpty()) {
            return refuse(refusals);
        }
        return new Decision(issue(context, request, prepared, estimate), null);
    }

    private static void checkPrepared(AuthorizationRequest request, PreparedRequest prepared,
            List<Refusal> refusals) {
        if (prepared == null) {
            return;
        }
        if (request.callerPrepared() != null
                && !prepared.payloadDigest().equals(request.callerPrepared().recomputeDigest())) {
            refusals.add(Refusal.of(RefusalReason.PAYLOAD_PROVENANCE_MISMATCH));
        }
        if (prepared.exceedsLimit()) {
            refusals.add(new Refusal(RefusalReason.REQUEST_TOO_LARGE, prepared.bodyBytes() + " bytes"));
        }
    }

    private static List<Integer> positions(ProviderRequest request) {
        return request.items().stream().flatMap(item -> item.planPositions().stream()).distinct().sorted().toList();
    }

    /**
     * Conditions 2–5 against the current workspace, for send-time revalidation of an authorized request: plan
     * mode, rights and items, opt-in and credential.
     */
    public List<Refusal> revalidate(Authorized authorized) {
        DispatchPermit permit = authorized.permit();
        if (executionContext != null) {
            Optional<ProviderRequest> built = executionContext.request(permit.requestId());
            List<Integer> positions = built.map(DispatchGate::positions).orElse(List.of());
            return contexts.load(permit.planId(), positions)
                    .map(c -> conditions(c, permit.operation(), authorized.optIn(), built.orElse(null)))
                    .orElse(List.of(new Refusal(RefusalReason.UNKNOWN_PLAN, "plan " + permit.planId())));
        }
        return contexts.load(permit.planId())
                .map(c -> conditions(c, permit.operation(), authorized.optIn(), authorized.prepared().request()))
                .orElse(List.of(new Refusal(RefusalReason.UNKNOWN_PLAN, "plan " + permit.planId())));
    }

    private List<Refusal> conditions(PlanDispatchContext context, Operation operation,
            com.github.denrzv.repertorytranslator.domain.provider.OptIn optIn, ProviderRequest request) {
        List<Refusal> refusals = new ArrayList<>(context.planProblems());
        if (request != null) {
            refusals.addAll(itemProblems(context, operation, request));
        }
        if (optIn == null || !optIn.covers(provider(), context.plan().planId(), context.plan().planDigest(),
                operation)) {
            refusals.add(Refusal.of(RefusalReason.NO_OPT_IN));
        }
        if (!credentials.present(provider())) {
            refusals.add(Refusal.of(RefusalReason.NO_CREDENTIAL));
        }
        return refusals;
    }

    private static List<Refusal> itemProblems(PlanDispatchContext context, Operation operation,
            ProviderRequest request) {
        List<Refusal> problems = new ArrayList<>();
        if (operation == Operation.GLOSSARY_LOOKUP || operation == Operation.GLOSSARY_ENTRIES) {
            return problems;
        }
        boolean create = operation == Operation.GLOSSARY_CREATE;
        for (RequestItem item : request.items()) {
            problems.addAll(context.itemProblems(item.planPositions(), !item.glossary().isEmpty(),
                    !create && !item.hints().isEmpty()));
        }
        return problems;
    }

    private PreparedRequest prepare(AuthorizationRequest request, ProviderRequest built, List<Refusal> refusals) {
        if (request.operation() == Operation.TRANSLATE) {
            return prepareTranslation(request.glossary(), built, refusals);
        }
        DeepLGlossaries glossaries = binding.glossaries();
        if (glossaries == null || built.glossarySet() == null) {
            refusals.add(new Refusal(RefusalReason.UNKNOWN_REQUEST, "the request applies no glossary"));
            return null;
        }
        return switch (request.operation()) {
            case GLOSSARY_LOOKUP -> glossaries.prepareLookup(built);
            case GLOSSARY_CREATE -> glossaries.prepareCreate(built);
            default -> prepareEntries(glossaries, built, request.glossaryId(), refusals);
        };
    }

    private static PreparedRequest prepareEntries(DeepLGlossaries glossaries, ProviderRequest built, String id,
            List<Refusal> refusals) {
        if (id == null) {
            refusals.add(new Refusal(RefusalReason.UNKNOWN_REQUEST, "no candidate glossary"));
            return null;
        }
        return glossaries.prepareEntries(built, id);
    }

    private PreparedRequest prepareTranslation(VerifiedGlossary glossary, ProviderRequest built,
            List<Refusal> refusals) {
        if (built.glossarySet() == null) {
            return binding.translation().prepare(built, null);
        }
        Instant validUntil = glossary == null ? null : glossary.verifiedAt().plusSeconds(dispatch.permitTtlSeconds());
        if (glossary == null || !glossary.matches(built.glossarySet()) || !clock.instant().isBefore(validUntil)) {
            refusals.add(Refusal.of(RefusalReason.GLOSSARY_NOT_VERIFIED));
            return null;
        }
        return binding.translation().prepare(built, glossary);
    }

    private ReservationEstimate estimate(PlanDispatchContext context, Operation operation, PreparedRequest prepared,
            List<Refusal> refusals) {
        if (!billable(operation) || prepared == null) {
            return null;
        }
        ReservationEstimate.Result result = ReservationEstimate.of(context.translationRole(),
                binding.translation().settings(), prepared);
        refusals.addAll(result.refusals());
        return result.estimate();
    }

    private void reserve(PlanDispatchContext context, AuthorizationRequest request, ReservationEstimate estimate,
            List<Refusal> refusals) {
        if (!billable(request.operation())) {
            return;
        }
        if (request.reservationId() == null) {
            refusals.add(Refusal.of(RefusalReason.NO_RESERVATION));
            return;
        }
        if (estimate == null) {
            return;
        }
        BudgetReservation.Scope scope = new BudgetReservation.Scope(context.plan().planId(),
                context.plan().planDigest(), provider(), Operation.TRANSLATE);
        String currency = estimate.amount().currency();
        BigDecimal amount = estimate.amount().amount();
        Optional<Refusal> refused = refusals.isEmpty()
                ? ledger.consume(request.reservationId(), scope, currency, amount)
                : ledger.check(request.reservationId(), scope, currency, amount);
        refused.ifPresent(refusals::add);
    }

    private boolean billable(Operation operation) {
        return operation == Operation.TRANSLATE && provider() != ProviderName.MOCK;
    }

    private Authorized issue(PlanDispatchContext context, AuthorizationRequest request, PreparedRequest prepared,
            ReservationEstimate estimate) {
        DispatchPermit permit = new DispatchPermit(UUID.randomUUID().toString(), context.plan().planId(),
                context.plan().planDigest(), context.plan().snapshotRef(), request.operation(), provider(),
                prepared.destination(), binding.translation().settingsFingerprint(), prepared.requestId(),
                prepared.payloadDigest(), estimate == null ? null : request.reservationId(),
                estimate == null ? null : estimate.amount().amount(),
                estimate == null ? null : estimate.amount().currency(),
                clock.instant().plusSeconds(dispatch.permitTtlSeconds()));
        registry.register(permit);
        return new Authorized(prepared, permit, request.optIn());
    }

    private static Decision refuse(List<Refusal> refusals) {
        return new Decision(null, new GateRefusal(refusals));
    }
}
