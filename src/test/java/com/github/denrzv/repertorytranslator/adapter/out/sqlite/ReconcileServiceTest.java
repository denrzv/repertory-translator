package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.application.accounting.UsageReconciler;
import com.github.denrzv.repertorytranslator.application.execution.ReconcileService;
import com.github.denrzv.repertorytranslator.domain.accounting.AccountingEvent;
import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.PriceUnit;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderUsage;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Task 2.4: owner reconciliation of unresolved charges, validation and conflicting decisions. */
class ReconcileServiceTest {

    private static final String RESERVATION = "res-1";
    private static final String USD = "USD";

    @TempDir
    Path workspace;

    private final ReconcileService service = new ReconcileService();

    private LedgerFixture.Seed heldCharge() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        AttemptRef ref = seed.ref(1, 1);
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", RESERVATION, 10_000L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.create(RESERVATION, scope, LedgerFixture.money("0.010000", USD));
            ledger.consume(ref, RESERVATION, scope, LedgerFixture.money("0.010000", USD));
            ledger.reconcileHeld(ref, RESERVATION, "UNKNOWN");
            return null;
        });
        return seed;
    }

    private ReconcileService.Result reconcile(AttemptRef ref, ReconcileService.Decision decision, String amount,
            String reason) {
        return LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> service.reconcile(ledger,
                new ReconcileService.Request(ref, decision, amount, reason)));
    }

    private BudgetReservationView balances() {
        return LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.balances(RESERVATION)).orElseThrow();
    }

    private List<AccountingEvent> events() {
        return LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.accountingEvents(RESERVATION));
    }

    @Test
    void ownerSettlesAnUnresolvedCharge() throws SQLException {
        LedgerFixture.Seed seed = heldCharge();
        AttemptRef ref = seed.ref(1, 1);

        ReconcileService.Result result = reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.010000",
                "provider invoice");

        assertThat(result.alreadyApplied()).isFalse();
        assertThat(result.settledAmount().text()).isEqualTo("0.010000");
        BudgetReservationView view = balances();
        assertThat(view.unresolved().text()).isEqualTo("0.000000");
        assertThat(view.settled().text()).isEqualTo("0.010000");
        assertThat(view.available().text()).isEqualTo("0.000000");
        assertThat(events()).extracting(AccountingEvent::kind)
                .containsExactly(AccountingEvent.Kind.RESERVE, AccountingEvent.Kind.HOLD,
                        AccountingEvent.Kind.RESOLVE, AccountingEvent.Kind.SETTLE);
        assertThat(events().get(2).reason()).isEqualTo("provider invoice");
        assertThat(events().get(3).reason()).isEqualTo("provider invoice");
    }

    @Test
    void ownerSettlesBelowTheHeldAmountAndReleasesTheRemainder() throws SQLException {
        LedgerFixture.Seed seed = heldCharge();
        AttemptRef ref = seed.ref(1, 1);

        ReconcileService.Result result = reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.006000",
                "partial invoice");

        assertThat(result.releasedAmount().text()).isEqualTo("0.004000");
        BudgetReservationView view = balances();
        assertThat(view.settled().text()).isEqualTo("0.006000");
        assertThat(view.unresolved().text()).isEqualTo("0.000000");
        assertThat(view.available().text()).isEqualTo("0.004000");
    }

    @Test
    void ownerSettlesAboveTheHeldAmountAndAccountsForTheOverage() throws SQLException {
        LedgerFixture.Seed seed = heldCharge();
        AttemptRef ref = seed.ref(1, 1);

        reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.012000", "invoice above hold");

        BudgetReservationView view = balances();
        assertThat(view.settled().text()).isEqualTo("0.012000");
        assertThat(view.unresolved().text()).isEqualTo("0.000000");
        assertThat(view.available().text()).isEqualTo("-0.002000");
    }

    @Test
    void ownerReleaseReturnsTheHoldToAvailable() throws SQLException {
        LedgerFixture.Seed seed = heldCharge();
        AttemptRef ref = seed.ref(1, 1);

        ReconcileService.Result result = reconcile(ref, ReconcileService.Decision.RELEASE, null, "not billed");

        assertThat(result.releasedAmount().text()).isEqualTo("0.010000");
        BudgetReservationView view = balances();
        assertThat(view.unresolved().text()).isEqualTo("0.000000");
        assertThat(view.settled().text()).isEqualTo("0.000000");
        assertThat(view.available().text()).isEqualTo("0.010000");
        assertThat(events().getLast().kind()).isEqualTo(AccountingEvent.Kind.RESOLVE);
    }

    @Test
    void conflictingRepeatedDecisionIsRefusedWithoutAccountingChanges() throws SQLException {
        LedgerFixture.Seed seed = heldCharge();
        AttemptRef ref = seed.ref(1, 1);
        reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.006000", "partial invoice");
        List<AccountingEvent> before = events();
        BudgetReservationView balancesBefore = balances();

        assertThatThrownBy(() -> reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.007000", "changed"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");
        assertThatThrownBy(() -> reconcile(ref, ReconcileService.Decision.RELEASE, null, "changed"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");

        assertThat(events()).isEqualTo(before);
        assertThat(balances()).isEqualTo(balancesBefore);
    }

    @Test
    void repeatedIdenticalDecisionIsIdempotent() throws SQLException {
        LedgerFixture.Seed seed = heldCharge();
        AttemptRef ref = seed.ref(1, 1);
        reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.006000", "partial invoice");
        List<AccountingEvent> before = events();
        BudgetReservationView balancesBefore = balances();

        ReconcileService.Result repeated = reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.006000",
                "partial invoice again");

        assertThat(repeated.alreadyApplied()).isTrue();
        assertThat(events()).isEqualTo(before);
        assertThat(balances()).isEqualTo(balancesBefore);
        assertThat(repeated.settledAmount().text()).isEqualTo("0.006000");
    }

    @Test
    void repeatedReleaseIsIdempotentAndConflictsWithSettlement() throws SQLException {
        LedgerFixture.Seed seed = heldCharge();
        AttemptRef ref = seed.ref(1, 1);
        reconcile(ref, ReconcileService.Decision.RELEASE, null, "not billed");
        List<AccountingEvent> before = events();

        ReconcileService.Result repeated = reconcile(ref, ReconcileService.Decision.RELEASE, null, "not billed");
        assertThat(repeated.alreadyApplied()).isTrue();
        assertThat(events()).isEqualTo(before);
        assertThatThrownBy(() -> reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.010000", "late"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");
        assertThat(events()).isEqualTo(before);
    }

    @Test
    void reasonAmountCurrencyAndRawPrecisionAreValidatedBeforeAnyChange() throws SQLException {
        LedgerFixture.Seed seed = heldCharge();
        AttemptRef ref = seed.ref(1, 1);
        List<AccountingEvent> before = events();
        BudgetReservationView balancesBefore = balances();

        assertThatThrownBy(() -> reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.006000", " "))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reason");
        assertThatThrownBy(() -> reconcile(ref, ReconcileService.Decision.SETTLE, null, "reason"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("requires an amount");
        assertThatThrownBy(() -> reconcile(ref, ReconcileService.Decision.SETTLE, "USD:0.0060001", "reason"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("never rounded");
        assertThatThrownBy(() -> reconcile(ref, ReconcileService.Decision.SETTLE, "EUR:0.006000", "reason"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("currency");
        assertThatThrownBy(() -> reconcile(ref, ReconcileService.Decision.RELEASE, "USD:0.001000", "reason"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("takes no amount");
        assertThatThrownBy(() -> reconcile(new AttemptRef(seed.runId(), 1, 9, Operation.TRANSLATE),
                ReconcileService.Decision.SETTLE, "USD:0.006000", "reason"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unknown attempt");

        assertThat(events()).isEqualTo(before);
        assertThat(balances()).isEqualTo(balancesBefore);
    }

    @Test
    void aLaterOwnerReleaseRestoresAvailableAfterOverages() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1", "rq-2", "rq-3"),
                LedgerFixture.DEEPL_100_USD);
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.TRANSLATE, "rq-1", RESERVATION, 2_000L);
        LedgerFixture.addAttempt(workspace, seed.runId(), 2, 1, Operation.TRANSLATE, "rq-2", RESERVATION, 2_000L);
        LedgerFixture.addAttempt(workspace, seed.runId(), 3, 1, Operation.TRANSLATE, "rq-3", RESERVATION, 1_000L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.create(RESERVATION, scope, LedgerFixture.money("0.005000", USD));
            ledger.consume(seed.ref(1, 1), RESERVATION, scope, LedgerFixture.money("0.002000", USD));
            ledger.consume(seed.ref(2, 1), RESERVATION, scope, LedgerFixture.money("0.002000", USD));
            ledger.reconcileHeld(seed.ref(2, 1), RESERVATION, "UNKNOWN");
            return null;
        });
        ProviderUsage usage = new ProviderUsage(35L, null, null, null, null, null, null, null, null, List.of());
        ProviderOutcome.Translated translated = new ProviderOutcome.Translated(new ProviderOutcome.Meta("rq-1",
                ProviderName.DEEPL, "deepl-v1", "a".repeat(64), "p".repeat(64)), Map.of(), usage, List.of());
        UsageReconciler reconciler = new UsageReconciler(TestImports.CLOCK, new JsonProfileReader(),
                new JsonProviderSettingsReader());
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> reconciler.reconcile(ledger,
                new UsageReconciler.Request(seed.ref(1, 1), LedgerFixture.money("0.002000", USD), translated)));
        assertThat(balances().available().text()).isEqualTo("-0.000500");
        var refused = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.consume(seed.ref(3, 1), RESERVATION, scope, LedgerFixture.money("0.001000", USD)));
        assertThat(refused).isPresent();
        assertThat(refused.get().reason()).isEqualTo(RefusalReason.RESERVATION_EXHAUSTED);

        reconcile(seed.ref(2, 1), ReconcileService.Decision.RELEASE, null, "confirmed unbilled");

        assertThat(balances().available().text()).isEqualTo("0.001500");
        var resumed = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.consume(seed.ref(3, 1), RESERVATION, scope, LedgerFixture.money("0.001000", USD)));
        assertThat(resumed).isEmpty();
        assertThat(balances().available().text()).isEqualTo("0.000500");
    }
}
