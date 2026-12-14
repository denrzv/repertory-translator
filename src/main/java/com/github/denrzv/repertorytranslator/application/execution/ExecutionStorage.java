package com.github.denrzv.repertorytranslator.application.execution;

import java.nio.file.Path;

/**
 * Opens one short execution transaction on the workspace (execute-translation-runs, design D5). The transaction
 * provides the persistent reservation ledger, run/work-item/attempt writes and candidate/selection writes on one
 * caller-owned connection; nothing commits until the callback returns successfully, and any failure rolls the whole
 * transaction back. Callers never keep it open across an HTTP exchange.
 */
public interface ExecutionStorage {

    <T> T inExecutionTransaction(Path workspace, Transaction<T> work);

    /** Callback receiving the transaction-bound ledger, run writes and candidate writes. */
    @FunctionalInterface
    interface Transaction<T> {
        T run(ExecutionTransaction transaction);
    }
}
