package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.accounting.AttemptAccounting;
import com.github.denrzv.repertorytranslator.application.accounting.ReservationLedger;
import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import java.util.Objects;
import java.util.Optional;

/**
 * Owner reconciliation of an unresolved charge (execute-translation-runs, design D6/D12). The reason must be
 * non-empty, a settlement amount is validated as entered before any rounding, its currency and attempt binding
 * must match the reservation, repeated identical decisions are idempotent and conflicting repeated decisions are
 * refused without accounting changes.
 */
public final class ReconcileService {

    public static final String REASON_REQUIRED = "a reason is required";
    public static final String CONFLICT = "conflicting repeated reconciliation decision for attempt ";
    public static final String OWNER_RECONCILED = "OWNER_RECONCILED";

    public enum Decision {
        SETTLE,
        RELEASE
    }

    /** A reconciliation request; {@code amount} is the raw {@code <CUR>:<amount>} for SETTLE, null for RELEASE. */
    public record Request(AttemptRef attemptRef, Decision decision, String amount, String reason) {

        public Request {
            Objects.requireNonNull(attemptRef, "attemptRef");
            Objects.requireNonNull(decision, "decision");
        }
    }

    /** The applied or idempotently repeated decision. */
    public record Result(AttemptRef attemptRef, String reservationId, Decision decision, Money settledAmount,
            Money releasedAmount, boolean alreadyApplied) {
    }

    /**
     * Applies owner reconciliation atomically on one run transaction: financial settlement, marking only
     * unresolved attempt/work-item states failed, and run-state recomputation. Completed successes, original
     * failure reasons and candidates are preserved; no translation candidate or source data is changed.
     */
    public Result reconcile(ExecutionTransaction transaction, long runId, Request request) {
        Objects.requireNonNull(transaction, "transaction");
        Objects.requireNonNull(request, "request");
        if (request.attemptRef().runId() != runId) {
            throw new IllegalArgumentException("attempt does not belong to run " + runId);
        }
        Result result = reconcile(transaction.ledger(), request);
        transaction.runs().reconcileAttempt(request.attemptRef());
        int position = request.attemptRef().workItemPosition();
        if (transaction.runs().workItem(runId, position)
                .map(item -> item.state() == WorkItemState.UNRESOLVED).orElse(false)) {
            transaction.runs().transitionWorkItem(runId, position, WorkItemState.UNRESOLVED, WorkItemState.FAILED,
                    OWNER_RECONCILED);
        }
        RunState state = RunOrchestrator.computeRunStateAfterReconciliation(transaction, runId);
        transaction.runs().updateRunState(runId, state);
        return result;
    }

    /** Reconciles the held charge on the caller-owned transaction. */
    public Result reconcile(ReservationLedger ledger, Request request) {
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(request, "request");
        requireReason(request.reason());
        Optional<Money> settlement = settlementAmount(request);
        AttemptAccounting state = ledger.accounting(request.attemptRef());
        requireAccountableAttempt(state);
        if (settlement.isPresent()) {
            requireCurrency(state, settlement.get());
        }
        return switch (state.phase()) {
            case RESOLVED -> repeated(state, request, settlement);
            case HELD -> apply(ledger, state, request, settlement);
            default -> throw new IllegalStateException("attempt " + request.attemptRef()
                    + " has no held charge to reconcile (phase " + state.phase() + ")");
        };
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException(REASON_REQUIRED);
        }
    }

    private static Optional<Money> settlementAmount(Request request) {
        if (request.decision() == Decision.RELEASE) {
            if (request.amount() != null && !request.amount().isBlank()) {
                throw new IllegalArgumentException("a release decision takes no amount");
            }
            return Optional.empty();
        }
        if (request.amount() == null || request.amount().isBlank()) {
            throw new IllegalArgumentException("a settlement decision requires an amount");
        }
        return Optional.of(MoneyRules.parseEntry(request.amount()));
    }

    private static void requireAccountableAttempt(AttemptAccounting state) {
        if (state.reservationId() == null || state.reservationCurrency() == null || state.reservedAmount() == null) {
            throw new IllegalStateException("attempt " + state.attemptRef() + " is not bound to a reservation");
        }
    }

    private static void requireCurrency(AttemptAccounting state, Money amount) {
        if (!state.reservationCurrency().equals(amount.currency())) {
            throw new IllegalArgumentException("currency mismatch: reservation uses " + state.reservationCurrency()
                    + " but the settlement is " + amount.currency());
        }
    }

    private static Result repeated(AttemptAccounting state, Request request, Optional<Money> settlement) {
        boolean sameSettle = request.decision() == Decision.SETTLE && state.ownerSettled() && settlement.isPresent()
                && sameAmount(state.settledCost(), settlement.get());
        boolean sameRelease = request.decision() == Decision.RELEASE && !state.ownerSettled();
        if (!sameSettle && !sameRelease) {
            throw new IllegalStateException(CONFLICT + request.attemptRef());
        }
        Money settled = sameSettle ? state.settledCost() : null;
        Money released = sameRelease ? state.reservedAmount() : null;
        return new Result(request.attemptRef(), state.reservationId(), request.decision(), settled, released, true);
    }

    private static boolean sameAmount(Money left, Money right) {
        return left != null && left.currency().equals(right.currency())
                && MoneyRules.toMinor(left) == MoneyRules.toMinor(right);
    }

    private static Result apply(ReservationLedger ledger, AttemptAccounting state, Request request,
            Optional<Money> settlement) {
        Money held = state.heldAmount();
        if (request.decision() == Decision.RELEASE) {
            ledger.ownerRelease(state.attemptRef(), state.reservationId(), request.reason());
            return new Result(state.attemptRef(), state.reservationId(), request.decision(), null, held, false);
        }
        Money amount = settlement.orElseThrow();
        ledger.ownerSettle(state.attemptRef(), state.reservationId(), amount, request.reason());
        Money released = held != null && MoneyRules.toMinor(amount) < MoneyRules.toMinor(held)
                ? MoneyRules.fromMinor(Math.subtractExact(MoneyRules.toMinor(held), MoneyRules.toMinor(amount)),
                        held.currency())
                : null;
        return new Result(state.attemptRef(), state.reservationId(), request.decision(), amount, released, false);
    }
}
