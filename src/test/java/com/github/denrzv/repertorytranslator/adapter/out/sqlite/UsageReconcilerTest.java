package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.application.accounting.UsageReconciler;
import com.github.denrzv.repertorytranslator.application.execution.ReconcileService;
import com.github.denrzv.repertorytranslator.domain.accounting.AccountingEvent;
import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.accounting.UsageEvent;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.PriceUnit;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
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

/** Tasks 2.2 and 2.3: usage reconciliation, cost from usage fields, usage events and idempotence. */
class UsageReconcilerTest {

    private static final String RESERVATION = "res-1";
    private static final String USD = "USD";
    private static final String EUR = "EUR";
    private static final String FINGERPRINT = "a".repeat(64);

    @TempDir
    Path workspace;

    private final UsageReconciler reconciler = new UsageReconciler(TestImports.CLOCK, new JsonProfileReader(),
            new JsonProviderSettingsReader());


    private static ProviderOutcome.Meta meta(String requestId, ProviderName provider) {
        return new ProviderOutcome.Meta(requestId, provider, provider.id() + "-v1", FINGERPRINT, "p".repeat(64));
    }

    private static ProviderUsage usage(Long billed, Long input, Long cached, Long output, String req, String trace) {
        return new ProviderUsage(billed, input, cached, output, null, req, trace, null, null, List.of());
    }

    private LedgerFixture.Seed seedDeepL() throws SQLException {
        return LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
    }

    private LedgerFixture.Seed seedDeepL(int items) throws SQLException {
        List<String> requests = new java.util.ArrayList<>();
        for (int i = 0; i < items; i++) {
            requests.add("rq-" + (i + 1));
        }
        return LedgerFixture.seed(workspace, ProviderName.DEEPL, requests);
    }

    private void createAndReserve(LedgerFixture.Seed seed, AttemptRef ref, String scopeProvider, long reservedMinor,
            String budget, String currency) throws SQLException {
        var provider = ProviderName.parse(scopeProvider);
        LedgerFixture.addAttempt(workspace, seed.runId(), ref.workItemPosition(), ref.sequence(), ref.operation(),
                seed.requestIds().get(ref.workItemPosition() - 1), RESERVATION, reservedMinor);
        var scope = LedgerFixture.scope(seed, provider, Operation.TRANSLATE);
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.create(RESERVATION, scope, LedgerFixture.money(budget, currency));
            ledger.consume(ref, RESERVATION, scope, LedgerFixture.money(
                    com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules.fromMinor(reservedMinor,
                            currency).text(), currency));
            return null;
        });
    }

    private void addAndReserveExisting(LedgerFixture.Seed seed, AttemptRef ref, long reservedMinor, String currency)
            throws SQLException {
        LedgerFixture.addAttempt(workspace, seed.runId(), ref.workItemPosition(), ref.sequence(), ref.operation(),
                seed.requestIds().get(ref.workItemPosition() - 1), RESERVATION, reservedMinor);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        String amount = com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules
                .fromMinor(reservedMinor, currency).text();
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> ledger.consume(ref, RESERVATION, scope,
                LedgerFixture.money(amount, currency)));
    }

    private UsageReconciler.Result reconcile(AttemptRef ref, String reservedAmount, String currency,
            ProviderOutcome outcome) {
        return LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> reconciler.reconcile(ledger,
                new UsageReconciler.Request(ref, LedgerFixture.money(reservedAmount, currency), outcome)));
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
    void unusedReservationReleasedOnARefusal() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 7_050L, "0.010000", EUR);
        ProviderOutcome.Failed notSent = ProviderOutcome.Failed.notSent(meta("rq-1", ProviderName.DEEPL),
                "NO_OPT_IN");

        UsageReconciler.Result result = reconcile(ref, "0.007050", EUR, notSent);

        assertThat(result.action()).isEqualTo(UsageReconciler.Action.RELEASE);
        assertThat(result.usageEvent().billingCertainty()).isEqualTo(BillingCertainty.NOT_TRANSMITTED);
        assertThat(result.usageEvent().failureKind()).isEqualTo(FailureKind.NOT_SENT);
        assertThat(result.usageEvent().reportedUsage()).isEqualTo("UNKNOWN");
        BudgetReservationView view = balances();
        assertThat(view.available().text()).isEqualTo("0.010000");
        assertThat(view.outstanding().text()).isEqualTo("0.000000");
        assertThat(events()).extracting(AccountingEvent::kind)
                .containsExactly(AccountingEvent.Kind.RESERVE, AccountingEvent.Kind.RELEASE);
        assertThat(events().get(1).amount().text()).isEqualTo("0.007050");
    }

    @Test
    void reportedUsageReconciledAndRecordedWithTraceIds() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Translated translated = new ProviderOutcome.Translated(meta("rq-1", ProviderName.DEEPL),
                Map.of(), usage(46L, null, null, null, "prov-1", "trace-1"), List.of());

        UsageReconciler.Result result = reconcile(ref, "0.010000", EUR, translated);

        assertThat(result.action()).isEqualTo(UsageReconciler.Action.SETTLE);
        assertThat(result.usageEvent().providerRequestId()).isEqualTo("prov-1");
        assertThat(result.usageEvent().traceId()).isEqualTo("trace-1");
        assertThat(result.usageEvent().reportedUsage()).isEqualTo("{\"billedCharacters\":46}");
        assertThat(result.usageEvent().reservedEstimate().text()).isEqualTo("0.010000");
        assertThat(result.usageEvent().currency()).isEqualTo(EUR);
        BudgetReservationView view = balances();
        assertThat(view.settled().text()).isEqualTo("0.018400");
        assertThat(view.available().text()).isEqualTo("-0.008400");
        assertThat(view.outstanding().text()).isEqualTo("0.000000");
        assertThat(events()).filteredOn(e -> e.kind() == AccountingEvent.Kind.SETTLE)
                .extracting(e -> e.amount().text()).containsExactly("0.018400");
        assertThat(TestImports.rows(workspace, "SELECT provider_request_id || '|' || trace_id || '|' ||"
                + " reserved_amount_minor || '|' || currency || '|' || reported_usage || '|' || billing_certainty"
                + " FROM usage_event"))
                .containsExactly("prov-1|trace-1|10000|EUR|{\"billedCharacters\":46}|USAGE_REPORTED");
    }

    @Test
    void reportedUsageSettlesCostAndReleasesTheUnusedReserve() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Translated translated = new ProviderOutcome.Translated(meta("rq-1", ProviderName.DEEPL),
                Map.of(), usage(15L, null, null, null, null, null), List.of());

        reconcile(ref, "0.010000", EUR, translated);

        BudgetReservationView view = balances();
        assertThat(view.settled().text()).isEqualTo("0.006000");
        assertThat(view.available().text()).isEqualTo("0.004000");
        assertThat(view.outstanding().text()).isEqualTo("0.000000");
        assertThat(events()).filteredOn(e -> e.kind() == AccountingEvent.Kind.RELEASE)
                .extracting(e -> e.amount().text()).containsExactly("0.004000");
    }

    @Test
    void overageDrivesAvailableNegativeAndBlocksDispatch() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"),
                LedgerFixture.DEEPL_100_EUR);
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 2_000L, "0.003000", EUR);
        ProviderOutcome.Translated translated = new ProviderOutcome.Translated(meta("rq-1", ProviderName.DEEPL),
                Map.of(), usage(35L, null, null, null, null, null), List.of());

        reconcile(ref, "0.002000", EUR, translated);

        BudgetReservationView view = balances();
        assertThat(view.settled().text()).isEqualTo("0.003500");
        assertThat(view.available().text()).isEqualTo("-0.000500");
        assertThat(view.outstanding().text()).isEqualTo("0.000000");

        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 2, Operation.TRANSLATE, "rq-1", RESERVATION, 1_000L);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        var refusal = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> ledger.consume(seed.ref(1, 2), RESERVATION, scope,
                        LedgerFixture.money("0.001000", EUR)));
        assertThat(refusal).isPresent();
        assertThat(refusal.get().reason()).isEqualTo(RefusalReason.RESERVATION_EXHAUSTED);
        assertThat(balances().settled().text()).isEqualTo("0.003500");
        assertThat(balances().available().text()).isEqualTo("-0.000500");
    }

    @Test
    void reconcileTwiceIsIdempotentWithNoSecondEvent() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Translated translated = new ProviderOutcome.Translated(meta("rq-1", ProviderName.DEEPL),
                Map.of(), usage(15L, null, null, null, null, null), List.of());

        UsageReconciler.Result first = reconcile(ref, "0.010000", EUR, translated);
        List<String> before = TestImports.rows(workspace, "SELECT kind || ':' || amount_minor FROM accounting_event"
                + " ORDER BY sequence");
        BudgetReservationView balancesBefore = balances();
        UsageReconciler.Result second = reconcile(ref, "0.010000", EUR, translated);

        assertThat(first.alreadyReconciled()).isFalse();
        assertThat(first.cost().known()).isTrue();
        assertThat(second.alreadyReconciled()).isTrue();
        assertThat(second.action()).isEqualTo(first.action());
        assertThat(second.cost()).isEqualTo(first.cost());
        assertThat(second.cost().amount().text()).isEqualTo("0.006000");
        assertThat(second.usageEvent()).isEqualTo(first.usageEvent());
        assertThat(balances()).isEqualTo(balancesBefore);
        assertThat(TestImports.rows(workspace, "SELECT kind || ':' || amount_minor FROM accounting_event"
                + " ORDER BY sequence")).isEqualTo(before);
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM usage_event")).containsExactly("1");
    }

    @Test
    void accountingTransitionIsIdempotentIndependentlyOfUsageEventUniqueness() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Translated translated = new ProviderOutcome.Translated(meta("rq-1", ProviderName.DEEPL),
                Map.of(), usage(15L, null, null, null, null, null), List.of());
        reconcile(ref, "0.010000", EUR, translated);
        int eventsBefore = events().size();

        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.reconcileSettled(ref, RESERVATION, LedgerFixture.money("0.006000", EUR), "USAGE_REPORTED");
            return null;
        });
        assertThat(events()).hasSize(eventsBefore);
        assertThatThrownBy(() -> LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.reconcileSettled(ref, RESERVATION, LedgerFixture.money("0.007000", EUR), "USAGE_REPORTED");
            return null;
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");
        assertThat(events()).hasSize(eventsBefore);

        UsageEvent duplicate = new UsageEvent(ref, 2, "rq-1", ProviderName.DEEPL, "deepl-v1", FINGERPRINT,
                LedgerFixture.money("0.010000", EUR), "{\"billedCharacters\":15}", BillingCertainty.USAGE_REPORTED,
                null, null, null, TestImports.CLOCK.instant());
        assertThatThrownBy(() -> LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.recordUsage(duplicate);
            return null;
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("already exists");
        assertThatThrownBy(() -> TestImports.execute(workspace, "INSERT INTO usage_event (run_id, sequence,"
                + " request_id, position, attempt_sequence, operation, provider, contract_version,"
                + " settings_fingerprint, reserved_amount_minor, currency, reported_usage, billing_certainty,"
                + " recorded_at) VALUES (" + seed.runId() + ", 2, 'rq-1', 1, 1, 'TRANSLATE', 'deepl', 'deepl-v1', '"
                + FINGERPRINT + "', 10000, 'EUR', '46', 'USAGE_REPORTED', 'now')"))
                .isInstanceOf(SQLException.class).hasMessageContaining("UNIQUE");
        assertThatThrownBy(() -> TestImports.execute(workspace, "UPDATE usage_event SET reported_usage = '0'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("append-only");
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM usage_event")).containsExactly("1");
    }

    @Test
    void openAiCachedTokensArePricedAsInputAndNotDoubleCounted() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.OPENAI, List.of("rq-1"));
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "openai", 3_000L, "0.003000", USD);
        ProviderUsage usage = usage(null, 1_000L, 300L, 200L, "prov-1", "trace-1");
        ProviderOutcome.Translated translated = new ProviderOutcome.Translated(meta("rq-1", ProviderName.OPENAI),
                Map.of(), usage, List.of());

        UsageReconciler.Result result = reconcile(ref, "0.003000", USD, translated);

        assertThat(result.action()).isEqualTo(UsageReconciler.Action.SETTLE);
        assertThat(result.usageEvent().reportedUsage()).contains("\"inputTokens\":1000", "\"cachedTokens\":300",
                "\"outputTokens\":200");
        BudgetReservationView view = balances();
        assertThat(view.settled().text()).isEqualTo("0.001800");
        assertThat(view.available().text()).isEqualTo("0.001200");
    }

    @Test
    void missingOrInvalidUsageIsHeldNeverZero() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL(2);
        AttemptRef first = seed.ref(1, 1);
        createAndReserve(seed, first, "deepl", 7_050L, "0.020000", EUR);
        ProviderOutcome.Translated missing = new ProviderOutcome.Translated(meta("rq-1", ProviderName.DEEPL),
                Map.of(), ProviderUsage.ids("prov-1", "trace-1"), List.of());

        UsageReconciler.Result missingResult = reconcile(first, "0.007050", EUR, missing);

        assertThat(missingResult.action()).isEqualTo(UsageReconciler.Action.HOLD);
        assertThat(missingResult.usageEvent().reportedUsage()).isEqualTo("UNKNOWN");
        BudgetReservationView afterMissing = balances();
        assertThat(afterMissing.settled().text()).isEqualTo("0.000000");
        assertThat(afterMissing.unresolved().text()).isEqualTo("0.007050");
        assertThat(afterMissing.outstanding().text()).isEqualTo("0.000000");
        assertThat(events()).noneMatch(e -> e.kind() == AccountingEvent.Kind.SETTLE);

        AttemptRef second = seed.ref(2, 1);
        addAndReserveExisting(seed, second, 7_050L, EUR);
        ProviderOutcome.Translated invalid = new ProviderOutcome.Translated(meta("rq-2", ProviderName.DEEPL),
                Map.of(), usage(46L, 1L, null, null, null, null), List.of());
        UsageReconciler.Result invalidResult = reconcile(second, "0.007050", EUR, invalid);
        assertThat(invalidResult.action()).isEqualTo(UsageReconciler.Action.HOLD);
        BudgetReservationView afterInvalid = balances();
        assertThat(afterInvalid.unresolved().text()).isEqualTo("0.014100");
        assertThat(afterInvalid.settled().text()).isEqualTo("0.000000");
    }

    @Test
    void reportedUsageWithMissingOpenAiFieldsIsHeldNotSettled() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.OPENAI, List.of("rq-1"));
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "openai", 3_000L, "0.003000", USD);
        ProviderUsage partial = usage(null, 1_000L, 300L, null, "prov-1", "trace-1");
        ProviderOutcome.Translated translated = new ProviderOutcome.Translated(meta("rq-1", ProviderName.OPENAI),
                Map.of(), partial, List.of());

        UsageReconciler.Result result = reconcile(ref, "0.003000", USD, translated);

        assertThat(result.action()).isEqualTo(UsageReconciler.Action.HOLD);
        assertThat(result.usageEvent().billingCertainty()).isEqualTo(BillingCertainty.USAGE_REPORTED);
        assertThat(result.usageEvent().reportedUsage()).contains("\"inputTokens\":1000", "\"cachedTokens\":300");
        BudgetReservationView view = balances();
        assertThat(view.unresolved().text()).isEqualTo("0.003000");
        assertThat(view.settled().text()).isEqualTo("0.000000");
    }

    @Test
    void nonBillableGlossaryOperationsCreateNoFictitiousCharge() throws SQLException {
        LedgerFixture.Seed seed = LedgerFixture.seed(workspace, ProviderName.DEEPL, List.of("rq-1"));
        LedgerFixture.addAttempt(workspace, seed.runId(), 1, 1, Operation.GLOSSARY_CREATE, "rq-1", null, null);
        var scope = LedgerFixture.scope(seed, ProviderName.DEEPL, Operation.TRANSLATE);
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> {
            ledger.create(RESERVATION, scope, LedgerFixture.money("0.010000", EUR));
            return null;
        });
        AttemptRef ref = new AttemptRef(seed.runId(), 1, 1, Operation.GLOSSARY_CREATE);
        ProviderOutcome.Failed uncertain = new ProviderOutcome.Failed(meta("rq-1", ProviderName.DEEPL),
                FailureKind.AMBIGUOUS, "TIMEOUT", null, ProviderUsage.UNKNOWN);

        UsageReconciler.Result result = LedgerFixture.tx(TestMemory.STORAGE, workspace,
                ledger -> reconciler.reconcile(ledger, new UsageReconciler.Request(ref,
                        LedgerFixture.money("0.010000", EUR), uncertain)));

        assertThat(result.action()).isEqualTo(UsageReconciler.Action.NONE);
        assertThat(result.usageEvent().reservedEstimate().text()).isEqualTo("0.000000");
        assertThat(events()).isEmpty();
        BudgetReservationView view = balances();
        assertThat(view.available().text()).isEqualTo("0.010000");
        assertThat(view.settled().text()).isEqualTo("0.000000");
        assertThat(view.unresolved().text()).isEqualTo("0.000000");
        assertThat(TestImports.rows(workspace, "SELECT reserved_amount_minor || '|' || currency FROM usage_event"))
                .containsExactly("0|EUR");
    }

    @Test
    void outcomeProvenanceMismatchIsRejectedBeforeAnyFinancialChange() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Meta meta = meta("rq-1", ProviderName.DEEPL);
        ProviderUsage usage = usage(15L, null, null, null, "prov-1", "trace-1");

        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, translated(new ProviderOutcome.Meta("rq-1",
                ProviderName.DEEPL, "wrong-contract", FINGERPRINT, "p".repeat(64)), usage)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("contract version");
        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, translated(new ProviderOutcome.Meta("rq-1",
                ProviderName.DEEPL, "deepl-v1", "b".repeat(64), "p".repeat(64)), usage)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("settings fingerprint");
        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, translated(new ProviderOutcome.Meta("rq-other",
                ProviderName.DEEPL, "deepl-v1", FINGERPRINT, "p".repeat(64)), usage)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("request ID");
        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, translated(new ProviderOutcome.Meta("rq-1",
                ProviderName.OPENAI, "openai-v1", FINGERPRINT, "p".repeat(64)), usage)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("provider");
        ProviderOutcome.Failed notSent = ProviderOutcome.Failed.notSent(new ProviderOutcome.Meta("rq-1",
                ProviderName.DEEPL, "deepl-v1", "b".repeat(64), "p".repeat(64)), "NO_OPT_IN");
        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, notSent))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("settings fingerprint");

        assertThat(events()).extracting(AccountingEvent::kind).containsExactly(AccountingEvent.Kind.RESERVE);
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM usage_event")).containsExactly("0");
        BudgetReservationView view = balances();
        assertThat(view.outstanding().text()).isEqualTo("0.010000");
        assertThat(view.available().text()).isEqualTo("0.000000");
    }

    @Test
    void pricingProfileDigestMismatchIsRejectedBeforeSettlement() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Translated outcome = translated(meta("rq-1", ProviderName.DEEPL),
                usage(15L, null, null, null, null, null));
        TestImports.execute(workspace, "UPDATE translation_run SET profile_digest = '" + "b".repeat(64)
                + "' WHERE run_id = " + seed.runId());

        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, outcome))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("pricing profile digest");

        assertThat(events()).extracting(AccountingEvent::kind).containsExactly(AccountingEvent.Kind.RESERVE);
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM usage_event")).containsExactly("0");
        assertThat(balances().settled().text()).isEqualTo("0.000000");

        TestImports.execute(workspace, "UPDATE translation_run SET profile_digest = NULL WHERE run_id = "
                + seed.runId());
        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, outcome))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("no pinned pricing profile");
        assertThat(events()).extracting(AccountingEvent::kind).containsExactly(AccountingEvent.Kind.RESERVE);
    }

    @Test
    void pricingModelMismatchIsRejectedBeforeSettlement() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        TestImports.execute(workspace, "UPDATE translation_run SET settings_json = '{\"format\":\"repertory-provider-"
                + "settings\",\"formatVersion\":1,\"deepl\":{\"plan\":\"PRO\",\"modelType\":"
                + "\"prefer_quality_optimized\"}}' WHERE run_id = " + seed.runId());

        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, translated(meta("rq-1", ProviderName.DEEPL),
                usage(15L, null, null, null, null, null))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("model");

        assertThat(events()).extracting(AccountingEvent::kind).containsExactly(AccountingEvent.Kind.RESERVE);
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM usage_event")).containsExactly("0");
        assertThat(balances().settled().text()).isEqualTo("0.000000");
    }

    @Test
    void mismatchedPinnedPriceCurrencyIsRejectedBeforeFundsMove() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        String usdProfile = "{\"format\":\"repertory-estimate-profile\",\"formatVersion\":1,"
                + "\"roles\":{\"translation\":{\"provider\":\"deepl\",\"model\":\"quality_optimized\","
                + "\"price\":{\"unit\":\"CHARACTER\",\"currency\":\"USD\",\"effectiveDate\":\"2026-12-01\","
                + "\"perMillion\":\"400\"},\"billedComponents\":[\"SOURCE\",\"CONTEXT\"]}}}";
        TestImports.execute(workspace, "UPDATE translation_plan SET profile_json = '" + usdProfile
                + "' WHERE plan_id = " + seed.planId());

        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, translated(meta("rq-1", ProviderName.DEEPL),
                usage(15L, null, null, null, null, null))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("currency");

        assertThat(events()).extracting(AccountingEvent::kind).containsExactly(AccountingEvent.Kind.RESERVE);
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM usage_event")).containsExactly("0");
        BudgetReservationView view = balances();
        assertThat(view.outstanding().text()).isEqualTo("0.010000");
        assertThat(view.settled().text()).isEqualTo("0.000000");
    }

    @Test
    void conflictingRepeatedOutcomeIsRefusedWithoutFinancialChanges() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Meta meta = meta("rq-1", ProviderName.DEEPL);
        reconcile(ref, "0.010000", EUR, translated(meta, usage(15L, null, null, null, "prov-1", "trace-1")));
        List<AccountingEvent> eventsBefore = events();
        BudgetReservationView balancesBefore = balances();
        List<String> usageBefore = TestImports.rows(workspace, "SELECT * FROM usage_event");

        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, translated(meta,
                usage(20L, null, null, null, "prov-1", "trace-1"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");
        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, translated(meta,
                usage(15L, null, null, null, "prov-1", "trace-2"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");
        ProviderOutcome.Failed failed = new ProviderOutcome.Failed(meta, FailureKind.INVALID_OUTPUT,
                "MALFORMED_JSON", null, usage(15L, null, null, null, "prov-1", "trace-1"));
        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, failed))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");
        ProviderOutcome.Failed unknown = new ProviderOutcome.Failed(meta, FailureKind.AMBIGUOUS, "TIMEOUT", null,
                ProviderUsage.UNKNOWN);
        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, unknown))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");

        assertThat(events()).isEqualTo(eventsBefore);
        assertThat(balances()).isEqualTo(balancesBefore);
        assertThat(TestImports.rows(workspace, "SELECT * FROM usage_event")).isEqualTo(usageBefore);
    }

    @Test
    void conflictingPricingInputIsRefusedOnReplay() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Translated outcome = translated(meta("rq-1", ProviderName.DEEPL),
                usage(15L, null, null, null, null, null));
        reconcile(ref, "0.010000", EUR, outcome);
        List<AccountingEvent> eventsBefore = events();
        BudgetReservationView balancesBefore = balances();
        String changedPrice = "{\"format\":\"repertory-estimate-profile\",\"formatVersion\":1,"
                + "\"roles\":{\"translation\":{\"provider\":\"deepl\",\"model\":\"quality_optimized\","
                + "\"price\":{\"unit\":\"CHARACTER\",\"currency\":\"EUR\",\"effectiveDate\":\"2026-12-01\","
                + "\"perMillion\":\"500\"},\"billedComponents\":[\"SOURCE\",\"CONTEXT\"]}}}";
        TestImports.execute(workspace, "UPDATE translation_plan SET profile_json = '" + changedPrice
                + "' WHERE plan_id = " + seed.planId());

        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, outcome))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");

        assertThat(events()).isEqualTo(eventsBefore);
        assertThat(balances()).isEqualTo(balancesBefore);
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM usage_event")).containsExactly("1");
    }

    @Test
    void identicalReplayAfterOwnerReconciliationReturnsOriginalOutcomeResult() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Meta meta = meta("rq-1", ProviderName.DEEPL);
        ProviderOutcome.Failed ambiguous = new ProviderOutcome.Failed(meta, FailureKind.AMBIGUOUS, "TIMEOUT", null,
                ProviderUsage.UNKNOWN);
        UsageReconciler.Result first = reconcile(ref, "0.010000", EUR, ambiguous);
        assertThat(first.action()).isEqualTo(UsageReconciler.Action.HOLD);
        ReconcileService owner = new ReconcileService();
        LedgerFixture.tx(TestMemory.STORAGE, workspace, ledger -> owner.reconcile(ledger,
                new ReconcileService.Request(ref, ReconcileService.Decision.SETTLE, "EUR:0.006000", "invoice")));
        List<AccountingEvent> eventsBefore = events();
        BudgetReservationView balancesBefore = balances();
        assertThat(balancesBefore.settled().text()).isEqualTo("0.006000");
        assertThat(balancesBefore.unresolved().text()).isEqualTo("0.000000");

        UsageReconciler.Result replay = reconcile(ref, "0.010000", EUR, ambiguous);

        assertThat(replay.alreadyReconciled()).isTrue();
        assertThat(replay.action()).isEqualTo(UsageReconciler.Action.HOLD);
        assertThat(replay.cost().known()).isFalse();
        assertThat(replay.usageEvent()).isEqualTo(first.usageEvent());
        assertThat(events()).isEqualTo(eventsBefore);
        assertThat(balances()).isEqualTo(balancesBefore);

        ProviderOutcome.Failed conflicting = new ProviderOutcome.Failed(meta, FailureKind.REJECTED, "HTTP_400", null,
                ProviderUsage.UNKNOWN);
        assertThatThrownBy(() -> reconcile(ref, "0.010000", EUR, conflicting))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("conflicting");
        assertThat(events()).isEqualTo(eventsBefore);
        assertThat(balances()).isEqualTo(balancesBefore);
    }

    private static ProviderOutcome.Translated translated(ProviderOutcome.Meta meta, ProviderUsage usage) {
        return new ProviderOutcome.Translated(meta, Map.of(), usage, List.of());
    }

    @Test
    void reservedEstimateMismatchIsRejectedBeforeAnyMutation() throws SQLException {
        LedgerFixture.Seed seed = seedDeepL();
        AttemptRef ref = seed.ref(1, 1);
        createAndReserve(seed, ref, "deepl", 10_000L, "0.010000", EUR);
        ProviderOutcome.Translated translated = new ProviderOutcome.Translated(meta("rq-1", ProviderName.DEEPL),
                Map.of(), usage(15L, null, null, null, null, null), List.of());

        assertThatThrownBy(() -> reconcile(ref, "0.009000", EUR, translated))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reserved estimate");

        assertThat(events()).hasSize(1);
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM usage_event")).containsExactly("0");
        assertThat(balances().available().text()).isEqualTo("0.000000");
    }
}
