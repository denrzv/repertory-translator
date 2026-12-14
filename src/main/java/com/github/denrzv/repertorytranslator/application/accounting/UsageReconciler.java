package com.github.denrzv.repertorytranslator.application.accounting;

import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.accounting.UsageCost;
import com.github.denrzv.repertorytranslator.domain.accounting.UsageEvent;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/**
 * Reconciles one dispatched operation's outcome against the persistent ledger and records its immutable usage
 * event (execute-translation-runs, design D6). Only provider usage fields determine a settled cost; missing or
 * invalid usage holds the reservation and is never settled at zero. Non-billable glossary and mock operations
 * create no accounting charge. Accounting transitions are idempotent per attempt, independently of the unique
 * usage outcome event per attempt.
 */
public final class UsageReconciler {

    public static final String REASON_NOT_TRANSMITTED = "NOT_TRANSMITTED";
    public static final String REASON_USAGE_REPORTED = "USAGE_REPORTED";
    public static final String REASON_UNKNOWN = "UNKNOWN";
    public static final String REASON_USAGE_COST_UNKNOWN = "USAGE_COST_UNKNOWN";
    private static final String ZERO = "0";

    /** One outcome to reconcile. {@code reservedEstimate} is the recorded reserve, or a zero-valued currency carrier. */
    public record Request(AttemptRef attemptRef, Money reservedEstimate, ProviderOutcome outcome,
            EstimateProfile.Role priceRole) {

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

    /** The recorded usage event and the ledger action, with an idempotence flag. */
    public record Result(UsageEvent usageEvent, Action action, UsageCost cost, boolean alreadyReconciled) {
    }

    private final Clock clock;

    public UsageReconciler(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Reconciles the outcome on the caller-owned transaction and returns the recorded usage event. */
    public Result reconcile(ReservationLedger ledger, Request request) {
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(request, "request");
        AttemptAccounting state = ledger.accounting(request.attemptRef());
        ProviderOutcome.Meta meta = request.outcome().meta();
        if (!state.requestId().equals(meta.requestId())) {
            throw new IllegalArgumentException("the outcome request ID does not match the attempt binding");
        }
        if (state.provider() != meta.provider()) {
            throw new IllegalArgumentException("the outcome provider does not match the attempt binding");
        }
        UsageCost cost = UsageCost.compute(meta.provider(), usageOf(request.outcome()), request.priceRole());
        boolean billable = request.attemptRef().operation() == Operation.TRANSLATE
                && meta.provider() != ProviderName.MOCK;
        if (billable) {
            requireReservationBinding(state, request.reservedEstimate());
        }
        Optional<UsageEvent> existing = ledger.usageEvent(request.attemptRef());
        if (existing.isPresent()) {
            return new Result(existing.get(), actionFor(state.phase()), cost, true);
        }
        if (!billable) {
            return nonBillable(ledger, request, meta, cost, state);
        }
        Action action = applyAccounting(ledger, request, cost, state);
        UsageEvent usage = newUsageEvent(ledger, request, state, meta, cost, state.reservedAmount());
        UsageEvent stored = ledger.recordUsage(usage);
        return new Result(stored, action, cost, state.phase() != AttemptAccounting.Phase.RESERVED);
    }

    private Result nonBillable(ReservationLedger ledger, Request request, ProviderOutcome.Meta meta, UsageCost cost,
            AttemptAccounting state) {
        Money zero = MoneyRules.exactAmount(ZERO, request.reservedEstimate().currency());
        UsageEvent usage = newUsageEvent(ledger, request, state, meta, cost, zero);
        UsageEvent stored = ledger.recordUsage(usage);
        return new Result(stored, Action.NONE, cost, false);
    }

    private UsageEvent newUsageEvent(ReservationLedger ledger, Request request, AttemptAccounting state,
            ProviderOutcome.Meta meta, UsageCost cost, Money reserved) {
        ProviderUsage usage = usageOf(request.outcome());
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

    private static Action applyAccounting(ReservationLedger ledger, Request request, UsageCost cost,
            AttemptAccounting state) {
        BillingCertainty certainty = request.outcome().billingCertainty();
        if (certainty == BillingCertainty.NOT_TRANSMITTED) {
            ledger.reconcileNotTransmitted(request.attemptRef(), state.reservationId(), REASON_NOT_TRANSMITTED);
            return Action.RELEASE;
        }
        if (certainty == BillingCertainty.USAGE_REPORTED && cost.known()) {
            ledger.reconcileSettled(request.attemptRef(), state.reservationId(), cost.amount(), REASON_USAGE_REPORTED);
            return Action.SETTLE;
        }
        String reason = cost.known() ? REASON_UNKNOWN : REASON_USAGE_COST_UNKNOWN;
        ledger.reconcileHeld(request.attemptRef(), state.reservationId(), reason);
        return Action.HOLD;
    }

    private static Action actionFor(AttemptAccounting.Phase phase) {
        return switch (phase) {
            case RELEASED -> Action.RELEASE;
            case SETTLED -> Action.SETTLE;
            case HELD -> Action.HOLD;
            default -> Action.NONE;
        };
    }

    private static ProviderUsage usageOf(ProviderOutcome outcome) {
        return outcome.usage() == null ? ProviderUsage.UNKNOWN : outcome.usage();
    }

    private static FailureKind failureKind(ProviderOutcome outcome) {
        return outcome instanceof ProviderOutcome.Failed failed ? failed.kind() : null;
    }
}
