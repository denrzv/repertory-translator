package fixtures.arch.application.accounting;

/** Architecture fixture: the accounting write surface guarded by the reconciler rule. */
public interface ReservationLedger {

    void reconcileSettled();

    void ownerSettle();
}
