package com.github.denrzv.repertorytranslator.application.accounting;

import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import java.util.Optional;

/**
 * The persistent reservation ledger (execute-translation-runs, design D6). The four balances are a projection of
 * immutable accounting events. The full reserve/reconcile/settle behavior is implemented in task 2.1; this port
 * names the persistent seam that replaces M4's in-memory ledger.
 */
public interface ReservationLedger {

    /** Creates a reservation scoped to one plan, provider and operation with the given budget. */
    void create(String reservationId, BudgetReservation.Scope scope, Money budget);

    /** The current balance projection, or empty when the reservation is unknown. */
    Optional<BudgetReservationView> balances(String reservationId);
}
