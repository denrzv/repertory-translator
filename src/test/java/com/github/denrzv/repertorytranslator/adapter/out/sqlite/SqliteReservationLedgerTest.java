package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.accounting.AccountingEvent;
import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Task 2.1: persistent reservation ledger, balances projection, concurrency, rollback and overflow. */
class SqliteReservationLedgerTest {

    private static final String USD = "USD";
    private static final String EUR = "EUR";
    private static final String RESERVATION = "res-1";

    @TempDir
    Path workspace;

    private static Money usd(String amount) {
        return LedgerFixture.money(amount, USD);
    }

    private List<AccountingEvent> events() {
        return LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.accountingEvents(RESERVATION));
    }

    private Optional<BudgetReservationView> balances(String reservationId) {
        return LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> ledger.balances(reservationId));
    }

    @Test
    void reservationSurvivesARestartWithItsBalancesIntact() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", RESERVATION, 7_050L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.create(RESERVATION, scope, usd("0.100000"));
            return ledger.consume(seed.ref(1, 1), RESERVATION, scope, usd("0.007050"));
        });

        SqliteWorkspaceStorage restarted = new SqliteWorkspaceStorage(TestImports.CLOCK);
        BudgetReservationView view = LedgerFixture.tx(restarted, workspace,
                ledger -> ledger.balances(RESERVATION)).orElseThrow();
        assertThat(view.available().text()).isEqualTo("0.092950");
        assertThat(view.outstanding().text()).isEqualTo("0.007050");
        assertThat(view.settled().text()).isEqualTo("0.000000");
        assertThat(view.unresolved().text()).isEqualTo("0.000000");
        List<AccountingEvent> events = LedgerFixture.tx(restarted, workspace,
                ledger -> ledger.accountingEvents(RESERVATION));
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().kind()).isEqualTo(AccountingEvent.Kind.RESERVE);
        assertThat(events.getFirst().attemptRef()).isEqualTo(seed.ref(1, 1));
    }

    @Test
    void reservationExhaustedBeforeDispatchChangesNothing() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", RESERVATION, 7_050L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        LedgerFixture.run(TestMemory.STORAGE, workspace,
                ledger -> ledger.create(RESERVATION, scope, usd("0.005000")));

        Optional<Refusal> refusal = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.consume(seed.ref(1, 1), RESERVATION, scope, usd("0.007050")));

        assertThat(refusal).isPresent();
        assertThat(refusal.get().reason()).isEqualTo(RefusalReason.RESERVATION_EXHAUSTED);
        BudgetReservationView view = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.balances(RESERVATION)).orElseThrow();
        assertThat(view.available().text()).isEqualTo("0.005000");
        assertThat(view.outstanding().text()).isEqualTo("0.000000");
        assertThat(events()).isEmpty();
    }

    @Test
    void balancesReconcileToTheBudget() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL,
                List.of("rq-1", "rq-2", "rq-3"));
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", RESERVATION, 30_000L);
        LedgerFixture.addAttempt(workspace, seed.runId(), 2, 1, Operation.TRANSLATE, "rq-2", RESERVATION, 10_000L);
        LedgerFixture.addAttempt(workspace, seed.runId(), 3, 1, Operation.TRANSLATE, "rq-3", RESERVATION, 5_000L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        BudgetReservationView view = LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.create(RESERVATION, scope, usd("0.100000"));
            ledger.consume(seed.ref(1, 1), RESERVATION, scope, usd("0.030000"));
            ledger.reconcileSettled(seed.ref(1, 1), RESERVATION, usd("0.020000"), "USAGE_REPORTED");
            ledger.consume(seed.ref(2, 1), RESERVATION, scope, usd("0.010000"));
            ledger.consume(seed.ref(3, 1), RESERVATION, scope, usd("0.005000"));
            ledger.reconcileHeld(seed.ref(3, 1), RESERVATION, "UNKNOWN");
            return ledger.balances(RESERVATION).orElseThrow();
        });

        assertThat(view.settled().text()).isEqualTo("0.020000");
        assertThat(view.outstanding().text()).isEqualTo("0.010000");
        assertThat(view.unresolved().text()).isEqualTo("0.005000");
        assertThat(view.available().text()).isEqualTo("0.065000");
        assertThat(view.available().amount()).isEqualByComparingTo(view.budget().amount()
                .subtract(view.settled().amount()).subtract(view.outstanding().amount())
                .subtract(view.unresolved().amount()));
    }

    @Test
    void rollbackOnFailureLeavesLedgerUnchanged() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", RESERVATION, 1_000L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        LedgerFixture.run(TestMemory.STORAGE, workspace,
                ledger -> ledger.create(RESERVATION, scope, usd("0.010000")));

        assertThatThrownBy(() -> TestMemory.STORAGE.inTransaction(workspace, ledger -> {
            ledger.consume(seed.ref(1, 1), RESERVATION, scope, usd("0.001000"));
            throw new IllegalStateException("injected failure after the reservation");
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("injected");

        BudgetReservationView view = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.balances(RESERVATION)).orElseThrow();
        assertThat(view.available().text()).isEqualTo("0.010000");
        assertThat(view.outstanding().text()).isEqualTo("0.000000");
        assertThat(events()).isEmpty();
    }

    @Test
    void scopeCurrencyAndAttemptBindingAreValidatedBeforeFinancialMutations() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", "res-other", 1_000L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        var otherScope = new com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation.Scope(
                seed.planId(), seed.planDigest(), ProviderName.OPENAI, Operation.TRANSLATE);
        LedgerFixture.run(TestMemory.STORAGE, workspace,
                ledger -> ledger.create(RESERVATION, scope, usd("0.010000")));

        Optional<Refusal> wrongScope = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.consume(seed.ref(1, 1), RESERVATION, otherScope, usd("0.001000")));
        Optional<Refusal> wrongCurrency = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.consume(seed.ref(1, 1), RESERVATION, scope,
                        LedgerFixture.money("0.001000", EUR)));
        Optional<Refusal> checkExhausted = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.check(RESERVATION, scope, usd("0.011000")));
        assertThat(wrongScope).isPresent();
        assertThat(wrongScope.get().reason()).isEqualTo(RefusalReason.RESERVATION_SCOPE_MISMATCH);
        assertThat(wrongCurrency).isPresent();
        assertThat(wrongCurrency.get().reason()).isEqualTo(RefusalReason.CURRENCY_MISMATCH);
        assertThat(checkExhausted).isPresent();
        assertThat(checkExhausted.get().reason()).isEqualTo(RefusalReason.RESERVATION_EXHAUSTED);
        assertThatThrownBy(() -> LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.consume(seed.ref(1, 1), RESERVATION, scope, usd("0.001000"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not bound");

        BudgetReservationView view = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.balances(RESERVATION)).orElseThrow();
        assertThat(view.available().text()).isEqualTo("0.010000");
        assertThat(events()).isEmpty();
    }

    @Test
    void createRejectsAnUnpublishedPlanScope() {
        LedgerFixture.Seed seed;
        try {
            seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
        var wrongDigest = new com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation.Scope(
                seed.planId(), "b".repeat(64), ProviderName.DEEPL, Operation.TRANSLATE);
        assertThatThrownBy(() -> LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> {
                    ledger.create("res-bad", wrongDigest, usd("0.010000"));
                    return null;
                })).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("published");
        assertThat(balances("res-bad")).isEmpty();
    }

    @Test
    void aggregateMonetaryOverflowIsRejectedBeforeCommit() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1", "rq-2"));
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", RESERVATION, 1L);
        LedgerFixture.addAttempt(workspace, seed.runId(), 2, 1, Operation.TRANSLATE, "rq-2", RESERVATION, 1L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        Money maximum = MoneyRules.fromMinor(Long.MAX_VALUE, USD);
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.create(RESERVATION, scope, usd("0.000002"));
            ledger.consume(seed.ref(1, 1), RESERVATION, scope, usd("0.000001"));
            ledger.consume(seed.ref(2, 1), RESERVATION, scope, usd("0.000001"));
            ledger.reconcileSettled(seed.ref(1, 1), RESERVATION, maximum, "USAGE_REPORTED");
            return null;
        });

        assertThatThrownBy(() -> LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.reconcileSettled(seed.ref(2, 1), RESERVATION, maximum, "USAGE_REPORTED");
            return null;
        })).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("overflow");

        BudgetReservationView view = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.balances(RESERVATION)).orElseThrow();
        assertThat(view.settled().text()).isEqualTo(maximum.text());
        assertThat(view.outstanding().text()).isEqualTo("0.000001");
        List<AccountingEvent> events = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.accountingEvents(RESERVATION));
        assertThat(events).filteredOn(e -> e.attemptRef().equals(seed.ref(2, 1)))
                .extracting(AccountingEvent::kind).containsExactly(AccountingEvent.Kind.RESERVE);
    }

    @Test
    void sixteenThreadsNeverConsumeMoreThanAvailable() throws Exception {
        List<String> requests = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            requests.add("rq-" + (i + 1));
        }
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, requests);
        for (int i = 0; i < 16; i++) {
            LedgerFixture.addAttempt(workspace, seed.runId(), i + 1, 1, Operation.TRANSLATE, requests.get(i),
                    RESERVATION, 1_000L);
        }
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        LedgerFixture.run(TestMemory.STORAGE, workspace,
                ledger -> ledger.create(RESERVATION, scope, usd("0.010000")));

        SqliteWorkspaceStorage storage = new SqliteWorkspaceStorage(TestImports.CLOCK);
        List<Optional<Refusal>> results = new ArrayList<>();
        List<Connection> connections = new ArrayList<>();
        try {
            // openForWrite preflight requires the workspace lock, so opens are sequential;
            // the BEGIN IMMEDIATE transactions themselves run concurrently on separate connections.
            SqliteWorkspace sqlite = new SqliteWorkspace(TestImports.CLOCK);
            for (int i = 0; i < 16; i++) {
                connections.add(sqlite.openForWrite(workspace));
            }
            CountDownLatch start = new CountDownLatch(1);
            List<Callable<Optional<Refusal>>> calls = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                AttemptRef ref = seed.ref(i + 1, 1);
                Connection connection = connections.get(i);
                calls.add(() -> {
                    start.await();
                    return storage.inTransaction(connection,
                            ledger -> ledger.consume(ref, RESERVATION, scope, usd("0.001000")));
                });
            }
            try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
                List<Future<Optional<Refusal>>> futures = calls.stream().map(pool::submit).toList();
                start.countDown();
                for (Future<Optional<Refusal>> future : futures) {
                    results.add(future.get());
                }
            }
        } finally {
            connections.forEach(SqliteWorkspace::closeQuietly);
        }

        assertThat(results).filteredOn(Optional::isEmpty).hasSize(10);
        assertThat(results).filteredOn(Optional::isPresent)
                .allSatisfy(r -> assertThat(r.get().reason()).isEqualTo(RefusalReason.RESERVATION_EXHAUSTED))
                .hasSize(6);
        BudgetReservationView view = LedgerFixture.tx(storage, workspace,
                ledger -> ledger.balances(RESERVATION)).orElseThrow();
        assertThat(view.outstanding().text()).isEqualTo("0.010000");
        assertThat(view.available().text()).isEqualTo("0.000000");
        List<AccountingEvent> stored = LedgerFixture.tx(storage, workspace,
                ledger -> ledger.accountingEvents(RESERVATION));
        assertThat(stored).filteredOn(e -> e.kind() == AccountingEvent.Kind.RESERVE).hasSize(10);
    }

    @Test
    void projectionAuditDetectsMismatchAndRebuildRestoresIt() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", RESERVATION, 10_000L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.create(RESERVATION, scope, usd("0.010000"));
            ledger.consume(seed.ref(1, 1), RESERVATION, scope, usd("0.010000"));
            ledger.reconcileSettled(seed.ref(1, 1), RESERVATION, usd("0.006000"), "USAGE_REPORTED");
            assertThat(ledger.verifyProjection(RESERVATION)).isEqualTo(3L);
            return null;
        });
        TestImports.execute(workspace, "UPDATE budget_ledger_projection SET settled_minor = 5000,"
                + " outstanding_minor = 0 WHERE reservation_id = 'res-1'");

        assertThatThrownBy(() -> LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.verifyProjection(RESERVATION);
            return null;
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("does not match");

        LedgerFixture.run(TestMemory.STORAGE, workspace, ledger -> ledger.rebuildProjection(RESERVATION));
        long verified = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.verifyProjection(RESERVATION));
        assertThat(verified).isEqualTo(3L);
        assertThat(balances(RESERVATION).orElseThrow().settled().text()).isEqualTo("0.006000");
    }

    @Test
    void historicalEventProcessingStaysLinearAndBounded() throws Exception {
        int count = 200;
        List<String> requests = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            requests.add("rq-" + (i + 1));
        }
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, requests);
        LedgerFixture.addAttempts(workspace, seed.runId(), requests, 1_000L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);

        try (Connection connection = new SqliteWorkspace(TestImports.CLOCK).openForWrite(workspace)) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("BEGIN IMMEDIATE");
            }
            CountingJdbcConnection counting = new CountingJdbcConnection(connection);
            SqliteReservationLedger ledger = new SqliteReservationLedger(counting.proxy(), TestImports.CLOCK);
            ledger.create(RESERVATION, scope, usd("0.200000"));
            for (int i = 0; i < count; i++) {
                AttemptRef ref = seed.ref(i + 1, 1);
                ledger.consume(ref, RESERVATION, scope, usd("0.001000"));
                ledger.reconcileSettled(ref, RESERVATION, usd("0.000800"), "USAGE_REPORTED");
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute("COMMIT");
            }

            assertThat(counting.accountingEventRows()).isBetween((long) count, 2L * count);
            assertThat(counting.maxRowsInOneAccountingQuery()).isLessThanOrEqualTo(3L);
            assertThat(counting.accountingEventQueries()).isBetween((long) count, 4L * count);
        }
        long verified = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.verifyProjection(RESERVATION));
        assertThat(verified).isEqualTo(3L * count);
        assertThat(balances(RESERVATION).orElseThrow().settled().text()).isEqualTo("0.160000");
    }

    @Test
    void doubleReservationAndImmutableEventEditsAreRejected() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", RESERVATION, 1_000L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.create(RESERVATION, scope, usd("0.010000"));
            ledger.consume(seed.ref(1, 1), RESERVATION, scope, usd("0.001000"));
            return null;
        });

        assertThatThrownBy(() -> LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.consume(seed.ref(1, 1), RESERVATION, scope, usd("0.001000"));
            return null;
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("already has");
        assertThat(events()).hasSize(1);
        assertThatThrownBy(() -> TestImports.execute(workspace,
                "UPDATE accounting_event SET amount_minor = 2"))
                .isInstanceOf(SQLException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> TestImports.execute(workspace, "DELETE FROM accounting_event"))
                .isInstanceOf(SQLException.class).hasMessageContaining("append-only");
    }
}
