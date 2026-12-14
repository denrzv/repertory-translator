package com.github.denrzv.repertorytranslator.application.accounting;

import java.nio.file.Path;

/**
 * Opens the persistent reservation ledger inside one short workspace write transaction. Ledger operations never
 * commit themselves, so a future run transaction can place them beside attempt, work-item, candidate and selection
 * writes in the same transaction.
 */
public interface AccountingStorage {

    /** Runs the work on one ledger view in one transaction; commits on success and rolls back on failure. */
    <T> T inTransaction(Path workspace, Transaction<T> work);

    /** Callback receiving the transaction-bound ledger. */
    @FunctionalInterface
    interface Transaction<T> {
        T run(ReservationLedger ledger);
    }
}
