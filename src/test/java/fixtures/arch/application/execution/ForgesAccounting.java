package fixtures.arch.application.execution;

import fixtures.arch.application.accounting.ReservationLedger;

/** Architecture fixture: a class writing accounting events outside the reconciler services. */
public final class ForgesAccounting {

    public void write(ReservationLedger ledger) {
        ledger.reconcileSettled();
        ledger.ownerSettle();
    }
}
