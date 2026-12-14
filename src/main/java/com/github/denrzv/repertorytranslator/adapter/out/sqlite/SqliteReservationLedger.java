package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.accounting.AttemptAccounting;
import com.github.denrzv.repertorytranslator.application.accounting.AttemptAccounting.Phase;
import com.github.denrzv.repertorytranslator.application.accounting.ReservationLedger;
import com.github.denrzv.repertorytranslator.application.accounting.RunBinding;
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
 * The persistent SQLite reservation ledger (execute-translation-runs, design D6/D11). Immutable
 * {@code accounting_event} rows are the source of truth; the four balances are materialized transactionally in
 * {@code budget_ledger_projection} and updated in the same caller-owned transaction as every event append. Each
 * financial operation reads only the reservation's projection and the indexed attempt-scoped events, so cost does
 * not grow with the reservation's historical event count. Full replay and projection-integrity validation run
 * only at an explicit recovery or audit boundary. This class never commits or rolls back.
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
    private static final String SELECT_PROJECTION = "SELECT outstanding_minor, settled_minor, unresolved_minor,"
            + " last_sequence FROM budget_ledger_projection WHERE reservation_id = ?";
    private static final String SELECT_ALL_EVENTS = "SELECT sequence, kind, amount_minor, currency, attempt_run_id,"
            + " attempt_position, attempt_sequence, attempt_operation, reason, recorded_at FROM accounting_event"
            + " WHERE reservation_id = ? ORDER BY sequence";
    private static final String SELECT_ATTEMPT_EVENTS = "SELECT sequence, kind, amount_minor, currency,"
            + " attempt_run_id, attempt_position, attempt_sequence, attempt_operation, reason, recorded_at"
            + " FROM accounting_event WHERE attempt_run_id = ? AND attempt_position = ? AND attempt_sequence = ?"
            + " AND attempt_operation = ? AND reservation_id = ? ORDER BY sequence";
    private static final String SELECT_ATTEMPT = "SELECT a.request_id, a.operation, a.reservation_id,"
            + " a.reserved_amount_minor, a.contract_version, a.settings_fingerprint, a.payload_digest,"
            + " r.plan_id, r.plan_digest, r.provider, r.contract_version, r.settings_fingerprint, r.settings_json,"
            + " r.profile_digest, p.plan_digest, p.profile_sha256, p.profile_json, p.status"
            + " FROM translation_attempt a JOIN translation_run r ON r.run_id = a.run_id"
            + " JOIN translation_plan p ON p.plan_id = r.plan_id WHERE a.run_id = ? AND a.position = ?"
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

    private record ProjectionRow(long outstandingMinor, long settledMinor, long unresolvedMinor,
            long lastSequence) {
    }

    private record AttemptRow(String requestId, Operation operation, String reservationId, Long reservedAmountMinor,
            String attemptContractVersion, String attemptSettingsFingerprint, String payloadDigest,
            long planId, String planDigest, String provider, String contractVersion, String settingsFingerprint,
            String settingsJson, String profileDigest, String planProfileSha256, String planProfileJson) {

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

    private record Change(ProjectionRow projection, List<AccountingEvent> created) {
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
            try (PreparedStatement p = connection.prepareStatement("INSERT INTO budget_ledger_projection"
                    + " (reservation_id, outstanding_minor, settled_minor, unresolved_minor, last_sequence)"
                    + " VALUES (?, 0, 0, 0, 0)")) {
                p.setString(1, reservationId);
                p.executeUpdate();
            }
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
        ProjectionRow projection = requireProjection(reservation);
        checkAvailableRange(reservation, projection);
        BudgetReservationView view = new BudgetReservationView(reservationId, reservation.scope(),
                MoneyRules.fromMinor(reservation.budgetMinor(), reservation.currency()),
                MoneyRules.fromMinor(projection.outstandingMinor(), reservation.currency()),
                MoneyRules.fromMinor(projection.settledMinor(), reservation.currency()),
                MoneyRules.fromMinor(projection.unresolvedMinor(), reservation.currency()));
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
        return exhausted(reservation, requireProjection(reservation), MoneyRules.toMinor(amount));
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
        List<AccountingEvent> attemptEvents = loadAttemptEvents(attemptRef, reservationId);
        if (!attemptEvents.isEmpty()) {
            throw new IllegalStateException("attempt " + attemptRef + " already has an accounting transition");
        }
        ProjectionRow projection = requireProjection(reservation);
        Optional<Refusal> exhausted = exhausted(reservation, projection, amountMinor);
        if (exhausted.isPresent()) {
            return exhausted;
        }
        appendEvents(reservation, attemptRef, attemptEvents, projection,
                List.of(new Pending(Kind.RESERVE, amountMinor, RESERVE_REASON)));
        return Optional.empty();
    }

    @Override
    public AttemptAccounting accounting(AttemptRef attemptRef) {
        Objects.requireNonNull(attemptRef, "attemptRef");
        AttemptRow attempt = attempt(attemptRef);
        String reservationId = attempt.reservationId();
        if (reservationId == null) {
            if (attempt.reservedAmountMinor() != null) {
                throw new IllegalStateException("attempt " + attemptRef + " has an amount without a reservation");
            }
            return new AttemptAccounting(attemptRef, attempt.requestId(), attempt.operation(),
                    attempt.attemptContractVersion(), attempt.attemptSettingsFingerprint(), attempt.payloadDigest(),
                    runBinding(attempt), null, null, null, Phase.NONE, null, null, false);
        }
        return toAccounting(attemptRef, transition(attemptRef, reservationId, attempt));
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
        appendEvents(transition, List.of(new Pending(Kind.RELEASE, reserve, reason)));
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
        appendEvents(transition, pending);
    }

    @Override
    public void reconcileHeld(AttemptRef attemptRef, String reservationId, String reason) {
        requireReason(reason);
        Transition transition = transition(attemptRef, reservationId);
        if (transition.phase().phase() == Phase.HELD) {
            return;
        }
        requirePhase(transition, Phase.RESERVED);
        appendEvents(transition, List.of(new Pending(Kind.HOLD, reserveMinor(transition), reason)));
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
        appendEvents(transition, List.of(new Pending(Kind.RESOLVE, heldMinor, reason),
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
        appendEvents(transition, List.of(new Pending(Kind.RESOLVE, heldMinor, reason)));
    }

    @Override
    public List<AccountingEvent> accountingEvents(String reservationId) {
        ReservationRow reservation = reservation(reservationId);
        if (reservation == null) {
            return List.of();
        }
        return List.copyOf(loadAllEvents(reservationId));
    }

    @Override
    public long verifyProjection(String reservationId) {
        ReservationRow reservation = requireReservation(reservationId);
        List<AccountingEvent> events = loadAllEvents(reservationId);
        ProjectionRow expected = replayProjection(reservation, events);
        ProjectionRow stored = requireProjection(reservation);
        if (!expected.equals(stored)) {
            throw new IllegalStateException("ledger projection for reservation " + reservationId
                    + " does not match its accounting events");
        }
        return events.size();
    }

    @Override
    public void rebuildProjection(String reservationId) {
        ReservationRow reservation = requireReservation(reservationId);
        List<AccountingEvent> events = loadAllEvents(reservationId);
        ProjectionRow expected = replayProjection(reservation, events);
        try (PreparedStatement s = connection.prepareStatement("INSERT INTO budget_ledger_projection"
                + " (reservation_id, outstanding_minor, settled_minor, unresolved_minor, last_sequence)"
                + " VALUES (?, ?, ?, ?, ?) ON CONFLICT(reservation_id) DO UPDATE SET"
                + " outstanding_minor = excluded.outstanding_minor, settled_minor = excluded.settled_minor,"
                + " unresolved_minor = excluded.unresolved_minor, last_sequence = excluded.last_sequence")) {
            s.setString(1, reservationId);
            s.setLong(2, expected.outstandingMinor());
            s.setLong(3, expected.settledMinor());
            s.setLong(4, expected.unresolvedMinor());
            s.setLong(5, expected.lastSequence());
            s.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot rebuild the ledger projection of reservation " + reservationId, e);
        }
    }

    private AttemptAccounting toAccounting(AttemptRef ref, Transition transition) {
        ReservationRow reservation = transition.reservation();
        AttemptRow attempt = transition.attempt();
        Money reserved = attempt.reservedAmountMinor() == null ? null
                : MoneyRules.fromMinor(attempt.reservedAmountMinor(), reservation.currency());
        PhaseData phase = transition.phase();
        return new AttemptAccounting(ref, attempt.requestId(), ref.operation(), attempt.attemptContractVersion(),
                attempt.attemptSettingsFingerprint(), attempt.payloadDigest(), runBinding(attempt),
                reservation.reservationId(), reserved, reservation.currency(), phase.phase(), phase.settledCost(),
                phase.heldAmount(), phase.ownerSettled());
    }

    private Transition transition(AttemptRef attemptRef, String reservationId) {
        Objects.requireNonNull(attemptRef, "attemptRef");
        requireText(reservationId, "reservationId");
        return transition(attemptRef, reservationId, attempt(attemptRef));
    }

    private Transition transition(AttemptRef attemptRef, String reservationId, AttemptRow attempt) {
        ReservationRow reservation = requireReservation(reservationId);
        requireBound(attempt, reservationId, reservation);
        List<AccountingEvent> events = loadAttemptEvents(attemptRef, reservationId);
        for (AccountingEvent event : events) {
            if (!event.amount().currency().equals(reservation.currency())) {
                throw new IllegalStateException("accounting event currency does not match its reservation");
            }
        }
        return new Transition(attemptRef, attempt, reservation, events,
                phase(events, attemptRef, reservation.currency()));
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

    private void appendEvents(Transition transition, List<Pending> pending) {
        ProjectionRow current = requireProjection(transition.reservation());
        appendEvents(transition.reservation(), transition.attemptRef(), transition.events(), current, pending);
    }

    private void appendEvents(ReservationRow reservation, AttemptRef attemptRef,
            List<AccountingEvent> attemptEvents, ProjectionRow current, List<Pending> pending) {
        Change change = applyPending(reservation, current, attemptEvents, attemptRef, pending);
        try (PreparedStatement update = connection.prepareStatement("UPDATE budget_ledger_projection SET"
                + " outstanding_minor = ?, settled_minor = ?, unresolved_minor = ?, last_sequence = ?"
                + " WHERE reservation_id = ? AND last_sequence = ?")) {
            update.setLong(1, change.projection().outstandingMinor());
            update.setLong(2, change.projection().settledMinor());
            update.setLong(3, change.projection().unresolvedMinor());
            update.setLong(4, change.projection().lastSequence());
            update.setString(5, reservation.reservationId());
            update.setLong(6, current.lastSequence());
            if (update.executeUpdate() != 1) {
                throw new IllegalStateException("ledger projection changed concurrently for reservation "
                        + reservation.reservationId());
            }
            try (PreparedStatement insert = connection.prepareStatement(INSERT_EVENT)) {
                for (AccountingEvent event : change.created()) {
                    bindEvent(insert, event);
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot append accounting events", e);
        }
    }

    private Change applyPending(ReservationRow reservation, ProjectionRow current,
            List<AccountingEvent> attemptEvents, AttemptRef attemptRef, List<Pending> pending) {
        AttemptBalance attempt = AttemptBalance.from(attemptEvents, attemptRef);
        long outstanding = current.outstandingMinor();
        long settled = current.settledMinor();
        long unresolved = current.unresolvedMinor();
        long sequence = current.lastSequence();
        Instant now = clock.instant();
        List<AccountingEvent> created = new ArrayList<>();
        for (Pending entry : pending) {
            long amount = entry.amountMinor();
            sequence = Math.addExact(sequence, 1);
            switch (entry.kind()) {
                case RESERVE -> {
                    outstanding = add(outstanding, amount);
                    attempt.reserve(amount);
                }
                case RELEASE -> {
                    attempt.release(amount);
                    outstanding = subtract(outstanding, amount);
                }
                case HOLD -> {
                    attempt.hold(amount);
                    outstanding = subtract(outstanding, amount);
                    unresolved = add(unresolved, amount);
                }
                case SETTLE -> {
                    long consumed = attempt.settle(amount);
                    outstanding = subtract(outstanding, consumed);
                    settled = add(settled, amount);
                }
                case RESOLVE -> {
                    attempt.resolve(amount);
                    unresolved = subtract(unresolved, amount);
                }
            }
            if (outstanding < 0 || settled < 0 || unresolved < 0) {
                throw new IllegalStateException("ledger balances must not be negative");
            }
            created.add(new AccountingEvent(reservation.reservationId(), sequence, entry.kind(),
                    MoneyRules.fromMinor(amount, reservation.currency()), attemptRef, entry.reason(), now));
        }
        ProjectionRow next = new ProjectionRow(outstanding, settled, unresolved, sequence);
        checkAvailableRange(reservation, next);
        return new Change(next, created);
    }

    /** The attempt-scoped outstanding and unresolved remainders, replayed only from its own bounded events. */
    private static final class AttemptBalance {

        private long outstanding;
        private long unresolved;

        private static AttemptBalance from(List<AccountingEvent> events, AttemptRef attemptRef) {
            AttemptBalance balance = new AttemptBalance();
            for (AccountingEvent event : events) {
                if (!event.attemptRef().equals(attemptRef)) {
                    continue;
                }
                long amount = MoneyRules.toMinor(event.amount());
                switch (event.kind()) {
                    case RESERVE -> balance.reserve(amount);
                    case RELEASE -> balance.release(amount);
                    case HOLD -> balance.hold(amount);
                    case SETTLE -> balance.settle(amount);
                    case RESOLVE -> balance.resolve(amount);
                }
            }
            return balance;
        }

        private void reserve(long amount) {
            outstanding = add(outstanding, amount);
        }

        private void release(long amount) {
            if (outstanding < amount) {
                throw new IllegalStateException("release exceeds the attempt's outstanding reservation");
            }
            outstanding -= amount;
        }

        private void hold(long amount) {
            if (outstanding < amount) {
                throw new IllegalStateException("hold exceeds the attempt's outstanding reservation");
            }
            outstanding -= amount;
            unresolved = add(unresolved, amount);
        }

        private long settle(long amount) {
            long consumed = Math.min(outstanding, amount);
            outstanding -= consumed;
            return consumed;
        }

        private void resolve(long amount) {
            if (unresolved < amount) {
                throw new IllegalStateException("resolve exceeds the attempt's unresolved charge");
            }
            unresolved -= amount;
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
                String runPlanDigest = r.getString(9);
                String planDigest = r.getString(15);
                String planStatus = r.getString(18);
                if (!runPlanDigest.equals(planDigest) || !"PUBLISHED".equals(planStatus)) {
                    throw new IllegalStateException("attempt run is not bound to its published plan");
                }
                return new AttemptRow(r.getString(1), Operation.valueOf(r.getString(2)), r.getString(3),
                        Values.readLong(r, 4), r.getString(5), r.getString(6), r.getString(7), r.getLong(8),
                        runPlanDigest, r.getString(10), r.getString(11), r.getString(12), r.getString(13),
                        r.getString(14), r.getString(16), r.getString(17));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read attempt " + ref, e);
        }
    }

    private static RunBinding runBinding(AttemptRow attempt) {
        return new RunBinding(attempt.planId(), attempt.planDigest(), attempt.providerName(),
                attempt.contractVersion(), attempt.settingsFingerprint(), attempt.settingsJson(),
                attempt.profileDigest(), attempt.planProfileSha256(), attempt.planProfileJson());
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

    private ReservationRow requireReservation(String reservationId) {
        ReservationRow reservation = reservation(reservationId);
        if (reservation == null) {
            throw new IllegalStateException("unknown reservation " + reservationId);
        }
        return reservation;
    }

    private ProjectionRow requireProjection(ReservationRow reservation) {
        try (PreparedStatement s = connection.prepareStatement(SELECT_PROJECTION)) {
            s.setString(1, reservation.reservationId());
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    throw new IllegalStateException("reservation " + reservation.reservationId()
                            + " has no balance projection");
                }
                ProjectionRow projection = new ProjectionRow(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4));
                if (projection.outstandingMinor() < 0 || projection.settledMinor() < 0
                        || projection.unresolvedMinor() < 0 || projection.lastSequence() < 0) {
                    throw new IllegalStateException("ledger projection balances must not be negative");
                }
                return projection;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read the ledger projection of reservation "
                    + reservation.reservationId(), e);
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

    private List<AccountingEvent> loadAttemptEvents(AttemptRef ref, String reservationId) {
        List<AccountingEvent> events = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(SELECT_ATTEMPT_EVENTS)) {
            int i = 1;
            s.setLong(i++, ref.runId());
            s.setInt(i++, ref.workItemPosition());
            s.setInt(i++, ref.sequence());
            s.setString(i++, ref.operation().name());
            s.setString(i, reservationId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    events.add(readEvent(reservationId, r));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read accounting events of attempt " + ref, e);
        }
        return events;
    }

    private List<AccountingEvent> loadAllEvents(String reservationId) {
        List<AccountingEvent> events = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(SELECT_ALL_EVENTS)) {
            s.setString(1, reservationId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    events.add(readEvent(reservationId, r));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read accounting events of reservation " + reservationId, e);
        }
        return events;
    }

    private static AccountingEvent readEvent(String reservationId, ResultSet r) throws SQLException {
        AttemptRef ref = new AttemptRef(r.getLong(5), r.getInt(6), r.getInt(7), Operation.valueOf(r.getString(8)));
        return new AccountingEvent(reservationId, r.getLong(1), Kind.valueOf(r.getString(2)),
                MoneyRules.fromMinor(r.getLong(3), r.getString(4)), ref, r.getString(9),
                Instant.parse(r.getString(10)));
    }

    /** Full replay of one reservation from immutable events; used only by audit/recovery boundaries. */
    private static ProjectionRow replayProjection(ReservationRow reservation, List<AccountingEvent> events) {
        Map<AttemptRef, AttemptBalance> attempts = new HashMap<>();
        long outstanding = 0;
        long settled = 0;
        long unresolved = 0;
        long sequence = 0;
        for (AccountingEvent event : events) {
            if (!event.reservationId().equals(reservation.reservationId())
                    || !event.amount().currency().equals(reservation.currency())) {
                throw new IllegalStateException("accounting event does not match its reservation");
            }
            long amount = MoneyRules.toMinor(event.amount());
            AttemptBalance attempt = attempts.computeIfAbsent(event.attemptRef(), key -> new AttemptBalance());
            switch (event.kind()) {
                case RESERVE -> {
                    outstanding = add(outstanding, amount);
                    attempt.reserve(amount);
                }
                case RELEASE -> {
                    attempt.release(amount);
                    outstanding = subtract(outstanding, amount);
                }
                case HOLD -> {
                    attempt.hold(amount);
                    outstanding = subtract(outstanding, amount);
                    unresolved = add(unresolved, amount);
                }
                case SETTLE -> {
                    long consumed = attempt.settle(amount);
                    outstanding = subtract(outstanding, consumed);
                    settled = add(settled, amount);
                }
                case RESOLVE -> {
                    attempt.resolve(amount);
                    unresolved = subtract(unresolved, amount);
                }
            }
            if (outstanding < 0 || settled < 0 || unresolved < 0) {
                throw new IllegalStateException("ledger balances must not be negative");
            }
            sequence = Math.max(sequence, event.sequence());
        }
        ProjectionRow projection = new ProjectionRow(outstanding, settled, unresolved, sequence);
        checkAvailableRange(reservation, projection);
        return projection;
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
        ReservationRow reservation = requireReservation(attempt.reservationId());
        requireBound(attempt, attempt.reservationId(), reservation);
        requireReservedAmount(attempt, MoneyRules.toMinor(usage.reservedEstimate()));
        requireCurrency(reservation, usage.reservedEstimate());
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

    private static Optional<Refusal> exhausted(ReservationRow reservation, ProjectionRow projection,
            long amountMinor) {
        BigInteger available = availableMinor(reservation, projection.outstandingMinor(),
                projection.settledMinor(), projection.unresolvedMinor());
        if (available.compareTo(BigInteger.valueOf(amountMinor)) < 0) {
            return Optional.of(Refusal.of(RefusalReason.RESERVATION_EXHAUSTED));
        }
        return Optional.empty();
    }

    private static BigInteger availableMinor(ReservationRow reservation, long outstanding, long settled,
            long unresolved) {
        return BigInteger.valueOf(reservation.budgetMinor()).subtract(BigInteger.valueOf(settled))
                .subtract(BigInteger.valueOf(outstanding)).subtract(BigInteger.valueOf(unresolved));
    }

    private static void checkAvailableRange(ReservationRow reservation, ProjectionRow projection) {
        BigInteger available = availableMinor(reservation, projection.outstandingMinor(), projection.settledMinor(),
                projection.unresolvedMinor());
        if (available.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) < 0
                || available.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            throw new IllegalArgumentException("monetary overflow in ledger projection");
        }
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
