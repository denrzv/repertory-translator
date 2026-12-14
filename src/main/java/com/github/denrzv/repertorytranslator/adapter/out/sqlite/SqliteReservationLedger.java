package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.accounting.AttemptAccounting;
import com.github.denrzv.repertorytranslator.application.accounting.AttemptAccounting.Phase;
import com.github.denrzv.repertorytranslator.application.accounting.ReservationLedger;
import com.github.denrzv.repertorytranslator.domain.accounting.AccountingEvent;
import com.github.denrzv.repertorytranslator.domain.accounting.AccountingEvent.Kind;
import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.accounting.UsageEvent;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The persistent SQLite reservation ledger (execute-translation-runs, design D6/D11). All reads and writes run on
 * the caller's connection inside the caller's transaction: this class never commits or rolls back, so the ledger
 * can compose with the run's pre-dispatch and post-response transactions. The four balances are recomputed from
 * immutable {@code accounting_event} rows on every operation; empty or negative application state is never
 * trusted, and aggregate overflow is rejected before any financial row is inserted.
 */
final class SqliteReservationLedger implements ReservationLedger {

    private static final String RESERVE_REASON = "RESERVE";
    private static final String INSERT_EVENT = "INSERT INTO accounting_event (reservation_id, sequence, kind,"
            + " amount_minor, currency, attempt_run_id, attempt_position, attempt_sequence, attempt_operation,"
            + " reason, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String INSERT_USAGE = "INSERT INTO usage_event (run_id, sequence, request_id, position,"
            + " attempt_sequence, operation, provider, contract_version, settings_fingerprint,"
            + " reserved_amount_minor, currency, reported_usage, billing_certainty, failure_kind, provider_request_id,"
            + " trace_id, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String SELECT_RESERVATION = "SELECT reservation_id, plan_id, plan_digest, provider,"
            + " operation, currency, budget_minor FROM budget_reservation WHERE reservation_id = ?";
    private static final String SELECT_EVENTS = "SELECT sequence, kind, amount_minor, currency, attempt_run_id,"
            + " attempt_position, attempt_sequence, attempt_operation, reason, recorded_at FROM accounting_event"
            + " WHERE reservation_id = ? ORDER BY sequence";
    private static final String SELECT_ATTEMPT = "SELECT a.request_id, a.operation, a.reservation_id,"
            + " a.reserved_amount_minor, r.plan_id, r.plan_digest, r.provider FROM translation_attempt a"
            + " JOIN translation_run r ON r.run_id = a.run_id WHERE a.run_id = ? AND a.position = ?"
            + " AND a.sequence = ? AND a.operation = ?";
    private static final String SELECT_USAGE = "SELECT sequence, request_id, provider, contract_version,"
            + " settings_fingerprint, reserved_amount_minor, currency, reported_usage, billing_certainty,"
            + " failure_kind, provider_request_id, trace_id, recorded_at FROM usage_event WHERE run_id = ?"
            + " AND position = ? AND attempt_sequence = ? AND operation = ?";

    private final Connection connection;
    private final Clock clock;

    /** A transaction-bound ledger; the connection's transaction is owned by the caller. */
    SqliteReservationLedger(Connection connection, Clock clock) {
        this.connection = connection;
        this.clock = clock;
    }

    private record ReservationRow(String reservationId, BudgetReservation.Scope scope, String currency,
            long budgetMinor) {
    }

    private record AttemptRow(String requestId, Operation operation, String reservationId, Long reservedAmountMinor,
            long planId, String planDigest, String provider) {

        ProviderName providerName() {
            return ProviderName.parse(provider);
        }
    }

    private record Pending(Kind kind, long amountMinor, String reason) {
    }

    private record PhaseData(Phase phase, Money settledCost, Money heldAmount, boolean ownerSettled) {
    }

    private record Transition(AttemptRef attemptRef, AttemptRow attempt, ReservationRow reservation,
            List<AccountingEvent> events, PhaseData phase) {
    }

    private static final class Projection {

        private final long outstanding;
        private final long settled;
        private final long unresolved;
        private final BigInteger available;

        private Projection(long budget, long outstanding, long settled, long unresolved) {
            this.outstanding = outstanding;
            this.settled = settled;
            this.unresolved = unresolved;
            this.available = BigInteger.valueOf(budget).subtract(BigInteger.valueOf(settled))
                    .subtract(BigInteger.valueOf(outstanding)).subtract(BigInteger.valueOf(unresolved));
            if (available.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) < 0
                    || available.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
                throw new IllegalArgumentException("monetary overflow in ledger projection");
            }
        }
    }

    @Override
    public void create(String reservationId, BudgetReservation.Scope scope, Money budget) {
        requireText(reservationId, "reservationId");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(budget, "budget");
        MoneyRules.exact(budget);
        MoneyRules.currency(budget.currency());
        if (budget.amount().signum() < 0) {
            throw new IllegalArgumentException("a budget must not be negative");
        }
        requirePublishedPlan(scope);
        try (PreparedStatement s = connection.prepareStatement("INSERT INTO budget_reservation (reservation_id,"
                + " plan_id, plan_digest, provider, operation, currency, budget_minor, created_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            s.setString(1, reservationId);
            s.setLong(2, scope.planId());
            s.setString(3, scope.planDigest());
            s.setString(4, scope.provider().id());
            s.setString(5, scope.operation().name());
            s.setString(6, budget.currency());
            s.setLong(7, MoneyRules.toMinor(budget));
            s.setString(8, clock.instant().toString());
            s.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot create reservation " + reservationId, e);
        }
    }

    @Override
    public Optional<BudgetReservationView> balances(String reservationId) {
        ReservationRow reservation = reservation(reservationId);
        if (reservation == null) {
            return Optional.empty();
        }
        List<AccountingEvent> events = loadEvents(reservationId);
        Projection projection = project(reservation, events);
        BudgetReservationView view = new BudgetReservationView(reservationId, reservation.scope(),
                MoneyRules.fromMinor(reservation.budgetMinor(), reservation.currency()),
                MoneyRules.fromMinor(projection.outstanding, reservation.currency()),
                MoneyRules.fromMinor(projection.settled, reservation.currency()),
                MoneyRules.fromMinor(projection.unresolved, reservation.currency()));
        view.available();
        return Optional.of(view);
    }

    @Override
    public Optional<Refusal> check(String reservationId, BudgetReservation.Scope scope, Money amount) {
        requireAmount(amount);
        Objects.requireNonNull(scope, "scope");
        ReservationRow reservation = reservation(reservationId);
        if (reservation == null) {
            return Optional.of(Refusal.of(RefusalReason.NO_RESERVATION));
        }
        Optional<Refusal> mismatch = scopeAndCurrency(reservation, scope, amount.currency());
        if (mismatch.isPresent()) {
            return mismatch;
        }
        Projection projection = project(reservation, loadEvents(reservationId));
        return exhausted(projection, MoneyRules.toMinor(amount));
    }

    @Override
    public Optional<Refusal> consume(AttemptRef attemptRef, String reservationId, BudgetReservation.Scope scope,
            Money amount) {
        Objects.requireNonNull(attemptRef, "attemptRef");
        Objects.requireNonNull(scope, "scope");
        requireAmount(amount);
        ReservationRow reservation = reservation(reservationId);
        if (reservation == null) {
            return Optional.of(Refusal.of(RefusalReason.NO_RESERVATION));
        }
        Optional<Refusal> mismatch = scopeAndCurrency(reservation, scope, amount.currency());
        if (mismatch.isPresent()) {
            return mismatch;
        }
        AttemptRow attempt = attempt(attemptRef);
        requireBound(attempt, reservationId, reservation);
        long amountMinor = MoneyRules.toMinor(amount);
        requireReservedAmount(attempt, amountMinor);
        List<AccountingEvent> events = loadEvents(reservationId);
        if (events.stream().anyMatch(event -> event.attemptRef().equals(attemptRef))) {
            throw new IllegalStateException("attempt " + attemptRef + " already has an accounting transition");
        }
        Projection projection = project(reservation, events);
        Optional<Refusal> exhausted = exhausted(projection, amountMinor);
        if (exhausted.isPresent()) {
            return exhausted;
        }
        appendEvents(reservation, attemptRef, events, List.of(new Pending(Kind.RESERVE, amountMinor, RESERVE_REASON)));
        return Optional.empty();
    }

    @Override
    public AttemptAccounting accounting(AttemptRef attemptRef) {
        Objects.requireNonNull(attemptRef, "attemptRef");
        AttemptRow attempt = attempt(attemptRef);
        if (attempt.reservationId() == null) {
            if (attempt.reservedAmountMinor() != null) {
                throw new IllegalStateException("attempt " + attemptRef + " has an amount without a reservation");
            }
            return new AttemptAccounting(attemptRef, attempt.requestId(), attempt.operation(), attempt.providerName(),
                    attempt.planId(), attempt.planDigest(), null, null, null, Phase.NONE, null, null, false);
        }
        Transition transition = transition(attemptRef, attempt.reservationId());
        return toAccounting(attemptRef, transition);
    }

    @Override
    public Optional<UsageEvent> usageEvent(AttemptRef attemptRef) {
        Objects.requireNonNull(attemptRef, "attemptRef");
        try (PreparedStatement s = connection.prepareStatement(SELECT_USAGE)) {
            bindAttempt(s, 1, attemptRef);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? Optional.of(readUsage(attemptRef, r)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read the usage event of attempt " + attemptRef, e);
        }
    }

    @Override
    public long nextUsageSequence(long runId) {
        if (runId < 1) {
            throw new IllegalArgumentException("runId must be at least 1");
        }
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT COALESCE(MAX(sequence), 0) + 1 FROM usage_event WHERE run_id = ?")) {
            s.setLong(1, runId);
            try (ResultSet r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read the next usage sequence for run " + runId, e);
        }
    }

    @Override
    public UsageEvent recordUsage(UsageEvent usageEvent) {
        Objects.requireNonNull(usageEvent, "usageEvent");
        MoneyRules.exact(usageEvent.reservedEstimate());
        MoneyRules.currency(usageEvent.reservedEstimate().currency());
        AttemptRow attempt = attempt(usageEvent.attemptRef());
        if (!attempt.requestId().equals(usageEvent.requestId())) {
            throw new IllegalArgumentException("the usage event request ID does not match the attempt binding");
        }
        if (attempt.providerName() != usageEvent.provider()) {
            throw new IllegalArgumentException("the usage event provider does not match the attempt binding");
        }
        validateUsageReservation(attempt, usageEvent);
        if (usageEvent(usageEvent.attemptRef()).isPresent()) {
            throw new IllegalStateException("a usage outcome event already exists for attempt "
                    + usageEvent.attemptRef());
        }
        insertUsage(usageEvent);
        return usageEvent;
    }

    @Override
    public void reconcileNotTransmitted(AttemptRef attemptRef, String reservationId, String reason) {
        requireReason(reason);
        Transition transition = transition(attemptRef, reservationId);
        if (transition.phase().phase() == Phase.RELEASED) {
            return;
        }
        requirePhase(transition, Phase.RESERVED);
        long reserve = reserveMinor(transition);
        appendEvents(transition.reservation(), attemptRef, transition.events(),
                List.of(new Pending(Kind.RELEASE, reserve, reason)));
    }

    @Override
    public void reconcileSettled(AttemptRef attemptRef, String reservationId, Money cost, String reason) {
        requireReason(reason);
        requireAmount(cost);
        Transition transition = transition(attemptRef, reservationId);
        requireCurrency(transition.reservation(), cost);
        long costMinor = MoneyRules.toMinor(cost);
        if (transition.phase().phase() == Phase.SETTLED) {
            if (transition.phase().settledCost() != null
                    && MoneyRules.toMinor(transition.phase().settledCost()) == costMinor) {
                return;
            }
            throw new IllegalStateException("conflicting settled cost for attempt " + attemptRef);
        }
        requirePhase(transition, Phase.RESERVED);
        long reserve = reserveMinor(transition);
        List<Pending> pending = new ArrayList<>();
        if (costMinor < reserve) {
            pending.add(new Pending(Kind.RELEASE, reserve - costMinor, reason));
        }
        pending.add(new Pending(Kind.SETTLE, costMinor, reason));
        appendEvents(transition.reservation(), attemptRef, transition.events(), pending);
    }

    @Override
    public void reconcileHeld(AttemptRef attemptRef, String reservationId, String reason) {
        requireReason(reason);
        Transition transition = transition(attemptRef, reservationId);
        if (transition.phase().phase() == Phase.HELD) {
            return;
        }
        requirePhase(transition, Phase.RESERVED);
        appendEvents(transition.reservation(), attemptRef, transition.events(),
                List.of(new Pending(Kind.HOLD, reserveMinor(transition), reason)));
    }

    @Override
    public void ownerSettle(AttemptRef attemptRef, String reservationId, Money amount, String reason) {
        requireReason(reason);
        requireAmount(amount);
        Transition transition = transition(attemptRef, reservationId);
        requireCurrency(transition.reservation(), amount);
        long amountMinor = MoneyRules.toMinor(amount);
        if (transition.phase().phase() == Phase.RESOLVED) {
            if (transition.phase().ownerSettled() && transition.phase().settledCost() != null
                    && MoneyRules.toMinor(transition.phase().settledCost()) == amountMinor) {
                return;
            }
            throw new IllegalStateException("conflicting repeated reconciliation decision for attempt " + attemptRef);
        }
        requirePhase(transition, Phase.HELD);
        long heldMinor = MoneyRules.toMinor(transition.phase().heldAmount());
        appendEvents(transition.reservation(), attemptRef, transition.events(), List.of(
                new Pending(Kind.RESOLVE, heldMinor, reason),
                new Pending(Kind.SETTLE, amountMinor, reason)));
    }

    @Override
    public void ownerRelease(AttemptRef attemptRef, String reservationId, String reason) {
        requireReason(reason);
        Transition transition = transition(attemptRef, reservationId);
        if (transition.phase().phase() == Phase.RESOLVED) {
            if (!transition.phase().ownerSettled()) {
                return;
            }
            throw new IllegalStateException("conflicting repeated reconciliation decision for attempt " + attemptRef);
        }
        requirePhase(transition, Phase.HELD);
        long heldMinor = MoneyRules.toMinor(transition.phase().heldAmount());
        appendEvents(transition.reservation(), attemptRef, transition.events(),
                List.of(new Pending(Kind.RESOLVE, heldMinor, reason)));
    }

    @Override
    public List<AccountingEvent> accountingEvents(String reservationId) {
        ReservationRow reservation = reservation(reservationId);
        if (reservation == null) {
            return List.of();
        }
        List<AccountingEvent> events = loadEvents(reservationId);
        project(reservation, events);
        return List.copyOf(events);
    }

    private AttemptAccounting toAccounting(AttemptRef ref, Transition transition) {
        ReservationRow reservation = transition.reservation();
        Money reserved = transition.attempt().reservedAmountMinor() == null ? null
                : MoneyRules.fromMinor(transition.attempt().reservedAmountMinor(), reservation.currency());
        PhaseData phase = transition.phase();
        return new AttemptAccounting(ref, transition.attempt().requestId(), ref.operation(),
                transition.attempt().providerName(), transition.attempt().planId(), transition.attempt().planDigest(),
                reservation.reservationId(), reserved, reservation.currency(), phase.phase(), phase.settledCost(),
                phase.heldAmount(), phase.ownerSettled());
    }

    private Transition transition(AttemptRef attemptRef, String reservationId) {
        Objects.requireNonNull(attemptRef, "attemptRef");
        requireText(reservationId, "reservationId");
        ReservationRow reservation = reservation(reservationId);
        if (reservation == null) {
            throw new IllegalStateException("unknown reservation " + reservationId);
        }
        AttemptRow attempt = attempt(attemptRef);
        requireBound(attempt, reservationId, reservation);
        List<AccountingEvent> events = loadEvents(reservationId);
        project(reservation, events);
        PhaseData phase = phase(events, attemptRef, reservation.currency());
        return new Transition(attemptRef, attempt, reservation, events, phase);
    }

    private PhaseData phase(List<AccountingEvent> events, AttemptRef attemptRef, String currency) {
        boolean reserve = false;
        boolean release = false;
        boolean settle = false;
        boolean hold = false;
        boolean resolve = false;
        long settledMinor = 0;
        long holdMinor = 0;
        long resolveMinor = 0;
        for (AccountingEvent event : events) {
            if (!event.attemptRef().equals(attemptRef)) {
                continue;
            }
            long amount = MoneyRules.toMinor(event.amount());
            switch (event.kind()) {
                case RESERVE -> reserve = true;
                case RELEASE -> release = true;
                case SETTLE -> {
                    settle = true;
                    settledMinor = add(settledMinor, amount);
                }
                case HOLD -> {
                    hold = true;
                    holdMinor = add(holdMinor, amount);
                }
                case RESOLVE -> {
                    resolve = true;
                    resolveMinor = add(resolveMinor, amount);
                }
            }
        }
        if (!reserve && !release && !settle && !hold && !resolve) {
            return new PhaseData(Phase.NONE, null, null, false);
        }
        if (hold) {
            if (resolve) {
                if (resolveMinor != holdMinor) {
                    throw new IllegalStateException("corrupt held-charge reconciliation for attempt " + attemptRef);
                }
                Money settled = settle ? MoneyRules.fromMinor(settledMinor, currency) : null;
                return new PhaseData(Phase.RESOLVED, settled, null, settle);
            }
            if (settle) {
                throw new IllegalStateException("a held attempt cannot also be settled for " + attemptRef);
            }
            return new PhaseData(Phase.HELD, null, MoneyRules.fromMinor(holdMinor, currency), false);
        }
        if (resolve) {
            throw new IllegalStateException("a resolve event requires a held charge for attempt " + attemptRef);
        }
        if (settle) {
            return new PhaseData(Phase.SETTLED, MoneyRules.fromMinor(settledMinor, currency), null, false);
        }
        if (release) {
            return new PhaseData(Phase.RELEASED, null, null, false);
        }
        return new PhaseData(Phase.RESERVED, null, null, false);
    }

    private static void requirePhase(Transition transition, Phase expected) {
        if (transition.phase().phase() != expected) {
            throw new IllegalStateException("conflicting accounting transition for attempt "
                    + transition.attemptRef() + ": expected " + expected + " but was "
                    + transition.phase().phase());
        }
    }

    private static long reserveMinor(Transition transition) {
        Long reserved = transition.attempt().reservedAmountMinor();
        if (reserved == null) {
            throw new IllegalStateException("attempt " + transition.attemptRef() + " has no reserved amount binding");
        }
        long sum = transition.events().stream()
                .filter(event -> event.attemptRef().equals(transition.attemptRef()))
                .filter(event -> event.kind() == Kind.RESERVE)
                .mapToLong(event -> MoneyRules.toMinor(event.amount())).reduce(0L, SqliteReservationLedger::add);
        if (sum != reserved) {
            throw new IllegalStateException("attempt reserved amount does not match its accounting events");
        }
        return reserved;
    }

    private void requireBound(AttemptRow attempt, String reservationId, ReservationRow reservation) {
        if (attempt.reservationId() == null || !attempt.reservationId().equals(reservationId)) {
            throw new IllegalArgumentException("attempt is not bound to reservation " + reservationId);
        }
        BudgetReservation.Scope scope = reservation.scope();
        if (attempt.operation() != scope.operation()) {
            throw new IllegalArgumentException("attempt operation does not match the reservation scope");
        }
        if (attempt.planId() != scope.planId() || !attempt.planDigest().equals(scope.planDigest())
                || !attempt.providerName().equals(scope.provider())) {
            throw new IllegalArgumentException("attempt run does not match the reservation scope");
        }
    }

    private static void requireReservedAmount(AttemptRow attempt, long amountMinor) {
        if (attempt.reservedAmountMinor() == null || attempt.reservedAmountMinor() != amountMinor) {
            throw new IllegalArgumentException("the reserved amount does not match the attempt binding");
        }
    }

    private void validateUsageReservation(AttemptRow attempt, UsageEvent usage) {
        if (attempt.reservationId() == null) {
            if (attempt.reservedAmountMinor() != null || usage.reservedEstimate().amount().signum() != 0) {
                throw new IllegalArgumentException("a non-billable usage event must have a zero reserved estimate");
            }
            return;
        }
        ReservationRow reservation = reservation(attempt.reservationId());
        if (reservation == null) {
            throw new IllegalStateException("attempt is bound to unknown reservation " + attempt.reservationId());
        }
        requireBound(attempt, attempt.reservationId(), reservation);
        requireReservedAmount(attempt, MoneyRules.toMinor(usage.reservedEstimate()));
        requireCurrency(reservation, usage.reservedEstimate());
    }

    private void appendEvents(ReservationRow reservation, AttemptRef attemptRef, List<AccountingEvent> current,
            List<Pending> pending) {
        long next = current.stream().mapToLong(AccountingEvent::sequence).max().orElse(0L);
        Instant now = clock.instant();
        List<AccountingEvent> created = new ArrayList<>();
        for (Pending entry : pending) {
            next = Math.addExact(next, 1);
            created.add(new AccountingEvent(reservation.reservationId(), next, entry.kind(),
                    MoneyRules.fromMinor(entry.amountMinor(), reservation.currency()), attemptRef, entry.reason(), now));
        }
        List<AccountingEvent> combined = new ArrayList<>(current);
        combined.addAll(created);
        project(reservation, combined);
        try (PreparedStatement s = connection.prepareStatement(INSERT_EVENT)) {
            for (AccountingEvent event : created) {
                bindEvent(s, event);
                s.addBatch();
            }
            s.executeBatch();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot append accounting events", e);
        }
    }

    private void bindEvent(PreparedStatement s, AccountingEvent event) throws SQLException {
        int i = 1;
        s.setString(i++, event.reservationId());
        s.setLong(i++, event.sequence());
        s.setString(i++, event.kind().name());
        s.setLong(i++, MoneyRules.toMinor(event.amount()));
        s.setString(i++, event.amount().currency());
        AttemptRef ref = event.attemptRef();
        s.setLong(i++, ref.runId());
        s.setInt(i++, ref.workItemPosition());
        s.setInt(i++, ref.sequence());
        s.setString(i++, ref.operation().name());
        if (event.reason() == null) {
            s.setNull(i++, Types.VARCHAR);
        } else {
            s.setString(i++, event.reason());
        }
        s.setString(i, event.recordedAt().toString());
    }

    private void insertUsage(UsageEvent usage) {
        try (PreparedStatement s = connection.prepareStatement(INSERT_USAGE)) {
            int i = 1;
            AttemptRef ref = usage.attemptRef();
            s.setLong(i++, ref.runId());
            s.setLong(i++, usage.sequence());
            s.setString(i++, usage.requestId());
            s.setInt(i++, ref.workItemPosition());
            s.setInt(i++, ref.sequence());
            s.setString(i++, ref.operation().name());
            s.setString(i++, usage.provider().id());
            s.setString(i++, usage.contractVersion());
            s.setString(i++, usage.settingsFingerprint());
            s.setLong(i++, MoneyRules.toMinor(usage.reservedEstimate()));
            s.setString(i++, usage.reservedEstimate().currency());
            s.setString(i++, usage.reportedUsage());
            s.setString(i++, usage.billingCertainty().name());
            if (usage.failureKind() == null) {
                s.setNull(i++, Types.VARCHAR);
            } else {
                s.setString(i++, usage.failureKind().name());
            }
            nullableText(s, i++, usage.providerRequestId());
            nullableText(s, i++, usage.traceId());
            s.setString(i, usage.recordedAt().toString());
            s.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot record the usage event for attempt " + usage.attemptRef(), e);
        }
    }

    private UsageEvent readUsage(AttemptRef ref, ResultSet r) throws SQLException {
        long sequence = r.getLong(1);
        String requestId = r.getString(2);
        ProviderName provider = ProviderName.parse(r.getString(3));
        String contractVersion = r.getString(4);
        String fingerprint = r.getString(5);
        Money reserved = MoneyRules.fromMinor(r.getLong(6), r.getString(7));
        String reportedUsage = r.getString(8);
        BillingCertainty certainty = BillingCertainty.valueOf(r.getString(9));
        String failure = r.getString(10);
        FailureKind failureKind = failure == null ? null : FailureKind.valueOf(failure);
        String providerRequestId = r.getString(11);
        String traceId = r.getString(12);
        Instant recordedAt = Instant.parse(r.getString(13));
        return new UsageEvent(ref, sequence, requestId, provider, contractVersion, fingerprint, reserved,
                reportedUsage, certainty, failureKind, providerRequestId, traceId, recordedAt);
    }

    private AttemptRow attempt(AttemptRef ref) {
        try (PreparedStatement s = connection.prepareStatement(SELECT_ATTEMPT)) {
            s.setLong(1, ref.runId());
            s.setInt(2, ref.workItemPosition());
            s.setInt(3, ref.sequence());
            s.setString(4, ref.operation().name());
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    throw new IllegalArgumentException("unknown attempt " + ref);
                }
                return new AttemptRow(r.getString(1), Operation.valueOf(r.getString(2)), r.getString(3),
                        Values.readLong(r, 4), r.getLong(5), r.getString(6), r.getString(7));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read attempt " + ref, e);
        }
    }

    private ReservationRow reservation(String reservationId) {
        if (reservationId == null) {
            return null;
        }
        try (PreparedStatement s = connection.prepareStatement(SELECT_RESERVATION)) {
            s.setString(1, reservationId);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    return null;
                }
                BudgetReservation.Scope scope = new BudgetReservation.Scope(r.getLong(2), r.getString(3),
                        ProviderName.parse(r.getString(4)), Operation.valueOf(r.getString(5)));
                return new ReservationRow(r.getString(1), scope, r.getString(6), r.getLong(7));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read reservation " + reservationId, e);
        }
    }

    private void requirePublishedPlan(BudgetReservation.Scope scope) {
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT 1 FROM translation_plan WHERE plan_id = ? AND plan_digest = ? AND status = 'PUBLISHED'")) {
            s.setLong(1, scope.planId());
            s.setString(2, scope.planDigest());
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    throw new IllegalArgumentException("plan " + scope.planId()
                            + " is not a published plan with the reservation's digest");
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot verify the reservation's plan", e);
        }
    }

    private List<AccountingEvent> loadEvents(String reservationId) {
        List<AccountingEvent> events = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(SELECT_EVENTS)) {
            s.setString(1, reservationId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    AttemptRef ref = new AttemptRef(r.getLong(5), r.getInt(6), r.getInt(7),
                            Operation.valueOf(r.getString(8)));
                    events.add(new AccountingEvent(reservationId, r.getLong(1), Kind.valueOf(r.getString(2)),
                            MoneyRules.fromMinor(r.getLong(3), r.getString(4)), ref, r.getString(9),
                            Instant.parse(r.getString(10))));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read accounting events of reservation " + reservationId, e);
        }
        return events;
    }

    private static Projection project(ReservationRow reservation, List<AccountingEvent> events) {
        Map<AttemptRef, Long> outstandingByAttempt = new HashMap<>();
        Map<AttemptRef, Long> unresolvedByAttempt = new HashMap<>();
        long outstanding = 0;
        long settled = 0;
        long unresolved = 0;
        for (AccountingEvent event : events) {
            if (!event.reservationId().equals(reservation.reservationId())
                    || !event.amount().currency().equals(reservation.currency())) {
                throw new IllegalStateException("accounting event does not match its reservation");
            }
            long amount = MoneyRules.toMinor(event.amount());
            AttemptRef ref = event.attemptRef();
            switch (event.kind()) {
                case RESERVE -> {
                    outstanding = add(outstanding, amount);
                    outstandingByAttempt.merge(ref, amount, SqliteReservationLedger::add);
                }
                case RELEASE -> {
                    long current = outstandingByAttempt.getOrDefault(ref, 0L);
                    if (current < amount) {
                        throw new IllegalStateException("release exceeds the attempt's outstanding reservation");
                    }
                    outstandingByAttempt.put(ref, current - amount);
                    outstanding = subtract(outstanding, amount);
                }
                case HOLD -> {
                    long current = outstandingByAttempt.getOrDefault(ref, 0L);
                    if (current < amount) {
                        throw new IllegalStateException("hold exceeds the attempt's outstanding reservation");
                    }
                    outstandingByAttempt.put(ref, current - amount);
                    outstanding = subtract(outstanding, amount);
                    unresolvedByAttempt.merge(ref, amount, SqliteReservationLedger::add);
                    unresolved = add(unresolved, amount);
                }
                case SETTLE -> {
                    long current = outstandingByAttempt.getOrDefault(ref, 0L);
                    long consumed = Math.min(current, amount);
                    outstandingByAttempt.put(ref, current - consumed);
                    outstanding = subtract(outstanding, consumed);
                    settled = add(settled, amount);
                }
                case RESOLVE -> {
                    long current = unresolvedByAttempt.getOrDefault(ref, 0L);
                    if (current < amount) {
                        throw new IllegalStateException("resolve exceeds the attempt's unresolved charge");
                    }
                    unresolvedByAttempt.put(ref, current - amount);
                    unresolved = subtract(unresolved, amount);
                }
            }
            if (outstanding < 0 || settled < 0 || unresolved < 0) {
                throw new IllegalStateException("ledger balances must not be negative");
            }
        }
        return new Projection(reservation.budgetMinor(), outstanding, settled, unresolved);
    }

    private static long add(long left, long right) {
        try {
            return Math.addExact(left, right);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("monetary overflow in ledger projection", e);
        }
    }

    private static long subtract(long left, long right) {
        try {
            return Math.subtractExact(left, right);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("monetary overflow in ledger projection", e);
        }
    }

    private static Optional<Refusal> scopeAndCurrency(ReservationRow reservation, BudgetReservation.Scope scope,
            String currency) {
        if (!reservation.scope().equals(scope)) {
            return Optional.of(Refusal.of(RefusalReason.RESERVATION_SCOPE_MISMATCH));
        }
        if (!reservation.currency().equals(currency)) {
            return Optional.of(new Refusal(RefusalReason.CURRENCY_MISMATCH,
                    reservation.currency() + " / " + currency));
        }
        return Optional.empty();
    }

    private static Optional<Refusal> exhausted(Projection projection, long amountMinor) {
        if (projection.available.compareTo(BigInteger.valueOf(amountMinor)) < 0) {
            return Optional.of(Refusal.of(RefusalReason.RESERVATION_EXHAUSTED));
        }
        return Optional.empty();
    }

    private static void requireAmount(Money amount) {
        Objects.requireNonNull(amount, "amount");
        MoneyRules.exact(amount);
        MoneyRules.currency(amount.currency());
        if (amount.amount().signum() < 0) {
            throw new IllegalArgumentException("a monetary amount must not be negative");
        }
    }

    private static void requireCurrency(ReservationRow reservation, Money amount) {
        if (!reservation.currency().equals(amount.currency())) {
            throw new IllegalArgumentException("currency mismatch: reservation uses " + reservation.currency()
                    + " but the amount is " + amount.currency());
        }
    }

    private static void requireReason(String reason) {
        requireText(reason, "reason");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    private static void bindAttempt(PreparedStatement s, int index, AttemptRef ref) throws SQLException {
        int i = index;
        s.setLong(i++, ref.runId());
        s.setInt(i++, ref.workItemPosition());
        s.setInt(i++, ref.sequence());
        s.setString(i, ref.operation().name());
    }

    private static void nullableText(PreparedStatement s, int index, String value) throws SQLException {
        if (value == null) {
            s.setNull(index, Types.VARCHAR);
        } else {
            s.setString(index, value);
        }
    }
}
