package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.accounting.ReservationLedger;

/** The transaction-bound ports of one short run transaction (execute-translation-runs, design D5). */
public interface ExecutionTransaction {

    /** The persistent reservation ledger on this transaction. */
    ReservationLedger ledger();

    /** Run publication, attempts, work items and run state on this transaction. */
    RunTransactionRepository runs();

    /** Immutable candidates and append-only selection history on this transaction. */
    CandidateRepository candidates();
}
