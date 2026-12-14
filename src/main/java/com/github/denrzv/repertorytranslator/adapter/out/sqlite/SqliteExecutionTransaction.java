package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.accounting.ReservationLedger;
import com.github.denrzv.repertorytranslator.application.execution.CandidateRepository;
import com.github.denrzv.repertorytranslator.application.execution.ExecutionTransaction;
import com.github.denrzv.repertorytranslator.application.execution.RunTransactionRepository;
import java.sql.Connection;
import java.time.Clock;

/** One short transaction's ports, all bound to the same caller-owned connection. */
final class SqliteExecutionTransaction implements ExecutionTransaction {

    private final ReservationLedger ledger;
    private final RunTransactionRepository runs;
    private final CandidateRepository candidates;

    SqliteExecutionTransaction(Connection connection, Clock clock) {
        this.ledger = new SqliteReservationLedger(connection, clock);
        this.runs = new SqliteRunTransactionRepository(connection);
        this.candidates = new SqliteCandidateRepository(connection);
    }

    @Override
    public ReservationLedger ledger() {
        return ledger;
    }

    @Override
    public RunTransactionRepository runs() {
        return runs;
    }

    @Override
    public CandidateRepository candidates() {
        return candidates;
    }
}
