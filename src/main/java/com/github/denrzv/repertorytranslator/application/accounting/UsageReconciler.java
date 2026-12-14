package com.github.denrzv.repertorytranslator.application.accounting;

import com.github.denrzv.repertorytranslator.application.planning.ProfileReader;
import com.github.denrzv.repertorytranslator.application.provider.ProviderSettingsReader;
import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.accounting.UsageCost;
import com.github.denrzv.repertorytranslator.domain.accounting.UsageEvent;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.estimate.RoleName;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.MockSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/**
 * Reconciles one dispatched operation's outcome against the persistent ledger and records its immutable usage
 * event (execute-translation-runs, design D6). Settlement uses only the pricing role pinned in the published
 * plan's profile, bound to the run's profile digest and its redacted provider settings model; a caller cannot
 * supply a rate. Outcome provider, request ID, contract version and settings fingerprint are validated against the
 * persisted run and attempt binding before any mutation. Only provider usage fields determine a settled cost;
 * missing or invalid usage holds the reservation and is never settled at zero. Non-billable glossary and mock
 * operations create no accounting charge. Accounting transitions are idempotent per attempt, independently of the
 * unique usage outcome event per attempt; an identical replay returns the persisted outcome result and a
 * conflicting replay is refused without financial changes.
 */
public final class UsageReconciler {

    public static final String REASON_NOT_TRANSMITTED = "NOT_TRANSMITTED";
    public static final String REASON_USAGE_REPORTED = "USAGE_REPORTED";
    public static final String REASON_UNKNOWN = "UNKNOWN";
    public static final String REASON_USAGE_COST_UNKNOWN = "USAGE_COST_UNKNOWN";
    public static final String REASON_IN_FLIGHT_RECOVERY = "IN_FLIGHT_RECOVERY";
    private static final String ZERO = "0";

    /** One outcome to reconcile. {@code reservedEstimate} is the recorded reserve, or a zero-valued currency carrier. */
    public record Request(AttemptRef attemptRef, Money reservedEstimate, ProviderOutcome outcome) {

        public Request {
            Objects.requireNonNull(attemptRef, "attemptRef");
            Objects.requireNonNull(reservedEstimate, "reservedEstimate");
            Objects.requireNonNull(outcome, "outcome");
            MoneyRules.exact(reservedEstimate);
        }
    }

    /** What the ledger did for this outcome. */
    public enum Action {
        NONE,
        RELEASE,
        SETTLE,
        HOLD
    }

    /** The recorded usage event and the outcome's ledger action, with an idempotence flag. */
    public record Result(UsageEvent usageEvent, Action action, UsageCost cost, boolean alreadyReconciled) {
    }

    private final Clock clock;
    private final ProfileReader profiles;
    private final ProviderSettingsReader providerSettings;

    public UsageReconciler(Clock clock, ProfileReader profiles, ProviderSettingsReader providerSettings) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.providerSettings = Objects.requireNonNull(providerSettings, "providerSettings");
    }

    /**
     * Holds the still-reserved charge of a crashed in-flight attempt without fabricating a provider usage outcome.
     * An attempt without a reservation or already outside the reserved state is left unchanged.
     */
    public void holdInFlight(ReservationLedger ledger, AttemptRef attemptRef) {
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(attemptRef, "attemptRef");
        AttemptAccounting state = ledger.accounting(attemptRef);
        if (state.reservationId() != null && state.phase() == AttemptAccounting.Phase.RESERVED) {
            ledger.reconcileHeld(attemptRef, state.reservationId(), REASON_IN_FLIGHT_RECOVERY);
        }
    }

    /** Reconciles the outcome on the caller-owned transaction and returns the recorded usage event. */
    public Result reconcile(ReservationLedger ledger, Request request) {
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(request, "request");
        AttemptAccounting state = ledger.accounting(request.attemptRef());
        ProviderOutcome.Meta meta = request.outcome().meta();
        validateOutcomeBinding(state, meta);
        boolean billable = request.attemptRef().operation() == Operation.TRANSLATE
                && meta.provider() != ProviderName.MOCK;
        EstimateProfile.Role role = null;
        if (billable) {
            requireReservationBinding(state, request.reservedEstimate());
            role = pinnedRole(state.runBinding(), meta.provider());
        }
        ProviderUsage usage = usageOf(request.outcome());
        Money expectedReserved = billable ? state.reservedAmount() : zeroOf(request);
        UsageCost cost = billable ? UsageCost.compute(meta.provider(), usage, role)
                : UsageCost.compute(meta.provider(), usage, null);
        if (billable && cost.known()) {
            requireCostCurrency(state, cost.amount());
        }
        Action action = outcomeAction(request.outcome().billingCertainty(), cost, billable);
        Optional<UsageEvent> existing = ledger.usageEvent(request.attemptRef());
        if (existing.isPresent()) {
            return replay(existing.get(), state, request, meta, usage, expectedReserved, cost, action);
        }
        if (billable) {
            applyAccounting(ledger, request, cost, state, action);
        }
        UsageEvent usageEvent = newUsageEvent(ledger, request, meta, usage, expectedReserved);
        UsageEvent stored = ledger.recordUsage(usageEvent);
        boolean already = billable && state.phase() != AttemptAccounting.Phase.RESERVED;
        return new Result(stored, action, cost, already);
    }

    private static void validateOutcomeBinding(AttemptAccounting state, ProviderOutcome.Meta meta) {
        if (!state.requestId().equals(meta.requestId())) {
            throw new IllegalArgumentException("the outcome request ID does not match the attempt binding");
        }
        RunBinding binding = state.runBinding();
        if (binding.provider() != meta.provider()) {
            throw new IllegalArgumentException("the outcome provider does not match the persisted run binding");
        }
        if (!state.contractVersion().equals(meta.contractVersion())) {
            throw new IllegalArgumentException(
                    "the outcome contract version does not match the persisted attempt binding");
        }
        if (!state.settingsFingerprint().equals(meta.settingsFingerprint())) {
            throw new IllegalArgumentException(
                    "the outcome settings fingerprint does not match the persisted attempt binding");
        }
        if (!state.payloadDigest().equals(meta.payloadDigest())) {
            throw new IllegalArgumentException(
                    "the outcome prepared-payload digest does not match the persisted attempt binding");
        }
    }

    private EstimateProfile.Role pinnedRole(RunBinding binding, ProviderName provider) {
        if (binding.profileDigest() == null || binding.planProfileSha256() == null
                || binding.planProfileJson() == null) {
            throw new IllegalStateException("the run has no pinned pricing profile");
        }
        if (!binding.profileDigest().equals(binding.planProfileSha256())) {
            throw new IllegalStateException("the run's pricing profile digest does not match the plan's pinned profile");
        }
        EstimateProfile profile = profiles.parse(binding.planProfileJson()).profile();
        EstimateProfile.Role role = profile.role(RoleName.TRANSLATION);
        if (role == null) {
            throw new IllegalStateException("the pinned pricing profile has no translation role");
        }
        ProviderSettingsFile settingsFile = providerSettings.parse(binding.settingsJson());
        ProviderSettings settings = settingsFile.section(provider)
                .orElseThrow(() -> new IllegalStateException("the run settings do not configure provider "
                        + provider.id()));
        String model = modelOf(settings);
        if (!provider.id().equals(role.provider())) {
            throw new IllegalStateException("the pinned translation price role provider does not match the run");
        }
        if (!model.equals(role.model())) {
            throw new IllegalStateException("the pinned translation price role model does not match the run settings");
        }
        return role;
    }

    private static String modelOf(ProviderSettings settings) {
        return switch (settings) {
            case DeepLSettings deepl -> deepl.modelType();
            case OpenAiSettings openai -> openai.model();
            case MockSettings ignored -> throw new IllegalStateException("the mock provider is not billable");
        };
    }

    private Result replay(UsageEvent existing, AttemptAccounting state, Request request, ProviderOutcome.Meta meta,
            ProviderUsage usage, Money expectedReserved, UsageCost cost, Action action) {
        AttemptRef ref = request.attemptRef();
        requireSame(ref, "request ID", meta.requestId(), existing.requestId());
        requireSame(ref, "provider", meta.provider(), existing.provider());
        requireSame(ref, "contract version", meta.contractVersion(), existing.contractVersion());
        requireSame(ref, "settings fingerprint", meta.settingsFingerprint(), existing.settingsFingerprint());
        if (!sameMoney(expectedReserved, existing.reservedEstimate())) {
            throw conflict(ref, "reserved estimate");
        }
        requireSame(ref, "reported usage", UsageCost.reportedUsage(usage), existing.reportedUsage());
        requireSame(ref, "billing certainty", request.outcome().billingCertainty(), existing.billingCertainty());
        requireSame(ref, "failure kind", failureKind(request.outcome()), existing.failureKind());
        requireSame(ref, "provider request ID", usage.providerRequestId(), existing.providerRequestId());
        requireSame(ref, "trace ID", usage.traceId(), existing.traceId());
        validatePersistedAccounting(state, cost, action, ref);
        UsageCost persisted = action == Action.SETTLE && state.settledCost() != null
                ? new UsageCost(true, state.settledCost(), "")
                : cost;
        return new Result(existing, action, persisted, true);
    }

    private static void validatePersistedAccounting(AttemptAccounting state, UsageCost cost, Action action,
            AttemptRef ref) {
        switch (action) {
            case SETTLE -> {
                if (state.phase() != AttemptAccounting.Phase.SETTLED || state.settledCost() == null
                        || !sameMoney(state.settledCost(), cost.amount())) {
                    throw conflict(ref, "pricing input or settled cost");
                }
            }
            case RELEASE -> {
                if (state.phase() != AttemptAccounting.Phase.RELEASED) {
                    throw conflict(ref, "released accounting state");
                }
            }
            case HOLD -> {
                if (state.phase() != AttemptAccounting.Phase.HELD
                        && state.phase() != AttemptAccounting.Phase.RESOLVED) {
                    throw conflict(ref, "held accounting state");
                }
            }
            default -> {
                if (state.phase() != AttemptAccounting.Phase.NONE) {
                    throw conflict(ref, "non-billable accounting state");
                }
            }
        }
    }

    private static void requireSame(AttemptRef ref, String field, Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw conflict(ref, field);
        }
    }

    private static IllegalStateException conflict(AttemptRef ref, String field) {
        return new IllegalStateException("conflicting repeated usage outcome for attempt " + ref + ": "
                + field + " differs");
    }

    private static boolean sameMoney(Money left, Money right) {
        return left != null && right != null && left.currency().equals(right.currency())
                && MoneyRules.toMinor(left) == MoneyRules.toMinor(right);
    }

    private static void requireCostCurrency(AttemptAccounting state, Money amount) {
        if (!state.reservationCurrency().equals(amount.currency())) {
            throw new IllegalArgumentException("currency mismatch: reservation uses " + state.reservationCurrency()
                    + " but the settled cost is " + amount.currency());
        }
    }

    private static Money zeroOf(Request request) {
        return MoneyRules.exactAmount(ZERO, request.reservedEstimate().currency());
    }

    private static Action outcomeAction(BillingCertainty certainty, UsageCost cost, boolean billable) {
        if (!billable) {
            return Action.NONE;
        }
        if (certainty == BillingCertainty.NOT_TRANSMITTED) {
            return Action.RELEASE;
        }
        if (certainty == BillingCertainty.USAGE_REPORTED && cost.known()) {
            return Action.SETTLE;
        }
        return Action.HOLD;
    }

    private UsageEvent newUsageEvent(ReservationLedger ledger, Request request, ProviderOutcome.Meta meta,
            ProviderUsage usage, Money reserved) {
        return new UsageEvent(request.attemptRef(), ledger.nextUsageSequence(request.attemptRef().runId()),
                meta.requestId(), meta.provider(), meta.contractVersion(), meta.settingsFingerprint(), reserved,
                UsageCost.reportedUsage(usage), request.outcome().billingCertainty(), failureKind(request.outcome()),
                usage.providerRequestId(), usage.traceId(), clock.instant());
    }

    private static void requireReservationBinding(AttemptAccounting state, Money reservedEstimate) {
        if (state.reservationId() == null || state.reservedAmount() == null || state.reservationCurrency() == null) {
            throw new IllegalStateException("the attempt is not bound to a reservation");
        }
        if (!state.reservationCurrency().equals(reservedEstimate.currency())
                || MoneyRules.toMinor(state.reservedAmount()) != MoneyRules.toMinor(reservedEstimate)) {
            throw new IllegalArgumentException("the reserved estimate does not match the attempt binding");
        }
        if (state.phase() == AttemptAccounting.Phase.NONE) {
            throw new IllegalStateException("the attempt has no reserved estimate to reconcile");
        }
    }

    private static void applyAccounting(ReservationLedger ledger, Request request, UsageCost cost,
            AttemptAccounting state, Action action) {
        switch (action) {
            case RELEASE -> ledger.reconcileNotTransmitted(request.attemptRef(), state.reservationId(),
                    REASON_NOT_TRANSMITTED);
            case SETTLE -> ledger.reconcileSettled(request.attemptRef(), state.reservationId(), cost.amount(),
                    REASON_USAGE_REPORTED);
            case HOLD -> ledger.reconcileHeld(request.attemptRef(), state.reservationId(),
                    cost.known() ? REASON_UNKNOWN : REASON_USAGE_COST_UNKNOWN);
            default -> {
                // Non-billable operations never write accounting events.
            }
        }
    }

    private static ProviderUsage usageOf(ProviderOutcome outcome) {
        return outcome.usage() == null ? ProviderUsage.UNKNOWN : outcome.usage();
    }

    private static FailureKind failureKind(ProviderOutcome outcome) {
        return outcome instanceof ProviderOutcome.Failed failed ? failed.kind() : null;
    }
}
