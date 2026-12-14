package com.github.denrzv.repertorytranslator.application.accounting;

import com.github.denrzv.repertorytranslator.domain.accounting.AccountingEvent;
import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.accounting.UsageEvent;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import java.util.List;
import java.util.Optional;

/**
 * The persistent reservation ledger (execute-translation-runs, design D6). The four balances are a projection of
 * immutable accounting events. Every mutation validates the reservation scope, currency and attempt binding before
 * any financial row is written, checks aggregate monetary overflow, and never commits: the caller owns the short
 * transaction, so the ledger can join the pre-dispatch and post-response transactions of a run.
 */
public interface ReservationLedger {

    /** Creates a reservation scoped to one published plan, provider and operation with the given exact budget. */
    void create(String reservationId, BudgetReservation.Scope scope, Money budget);

    /** The current balance projection, or empty when the reservation is unknown. */
    Optional<BudgetReservationView> balances(String reservationId);

    /** Reports why {@code amount} could not be consumed now, without changing anything. */
    Optional<Refusal> check(String reservationId, BudgetReservation.Scope scope, Money amount);

    /**
     * Atomically consumes {@code amount} for {@code attemptRef} from the reservation's available balance, binding
     * the attempt to the reservation and scope, or reports why not and changes nothing.
     */
    Optional<Refusal> consume(AttemptRef attemptRef, String reservationId, BudgetReservation.Scope scope,
            Money amount);

    /** The persisted accounting state and binding of one attempt. */
    AttemptAccounting accounting(AttemptRef attemptRef);

    /** The immutable usage event of one attempt, if it was already recorded. */
    Optional<UsageEvent> usageEvent(AttemptRef attemptRef);

    /** The next run-level usage sequence. */
    long nextUsageSequence(long runId);

    /** Records one immutable usage outcome event; at most one exists per attempt identity. */
    UsageEvent recordUsage(UsageEvent usageEvent);

    /** Records a not-transmitted outcome: releases the full reserve. Idempotent for the same attempt state. */
    void reconcileNotTransmitted(AttemptRef attemptRef, String reservationId, String reason);

    /**
     * Records a reported-usage outcome: settles the cost and releases any unused reserve. Idempotent for the same
     * settled cost; a conflicting cost for an already settled attempt is refused.
     */
    void reconcileSettled(AttemptRef attemptRef, String reservationId, Money cost, String reason);

    /** Records an unknown outcome: moves the reserve to unresolved. Idempotent for an already held attempt. */
    void reconcileHeld(AttemptRef attemptRef, String reservationId, String reason);

    /**
     * Owner settlement of a held charge with a non-empty reason: resolves the hold and settles the amount. Below
     * the held amount the remainder returns to available; above it the overage reduces available.
     */
    void ownerSettle(AttemptRef attemptRef, String reservationId, Money amount, String reason);

    /** Owner release of a held charge with a non-empty reason: returns the full hold to available. */
    void ownerRelease(AttemptRef attemptRef, String reservationId, String reason);

    /** All immutable accounting events of one reservation in sequence order. */
    List<AccountingEvent> accountingEvents(String reservationId);

    /**
     * Full replay integrity check at a recovery or audit boundary, never on every financial mutation: recomputes
     * the balances from the immutable accounting events and rejects a materialized projection that differs.
     *
     * @return the number of accounting events replayed
     */
    long verifyProjection(String reservationId);

    /**
     * Rebuilds the materialized balance projection from the immutable accounting events in the caller's
     * transaction, for recovery after a detected projection mismatch.
     */
    void rebuildProjection(String reservationId);
}
