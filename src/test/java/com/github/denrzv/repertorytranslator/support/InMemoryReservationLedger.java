package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.application.provider.ReservationLedger;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A compare-and-set reservation ledger for tests and the opt-in live smoke test. M4 has no production ledger, so
 * no billable permit can be issued from the CLI.
 */
public final class InMemoryReservationLedger implements ReservationLedger {

    private record Held(BudgetReservation reservation, AtomicReference<BigDecimal> unused) {
    }

    private final Map<String, Held> reservations = new ConcurrentHashMap<>();

    public InMemoryReservationLedger reserve(BudgetReservation reservation) {
        reservations.put(reservation.reservationId(), new Held(reservation,
                new AtomicReference<>(reservation.amount())));
        return this;
    }

    public BigDecimal unused(String reservationId) {
        return reservations.get(reservationId).unused().get();
    }

    @Override
    public Optional<Refusal> check(String reservationId, BudgetReservation.Scope scope, String currency,
            BigDecimal amount) {
        Held held = reservations.get(reservationId);
        Optional<Refusal> refused = refusal(held, scope, currency);
        if (refused.isPresent()) {
            return refused;
        }
        return held.unused().get().compareTo(amount) < 0 ? exhausted() : Optional.empty();
    }

    @Override
    public Optional<Refusal> consume(String reservationId, BudgetReservation.Scope scope, String currency,
            BigDecimal amount) {
        Held held = reservations.get(reservationId);
        Optional<Refusal> refused = refusal(held, scope, currency);
        if (refused.isPresent()) {
            return refused;
        }
        while (true) {
            BigDecimal unused = held.unused().get();
            if (unused.compareTo(amount) < 0) {
                return exhausted();
            }
            if (held.unused().compareAndSet(unused, unused.subtract(amount))) {
                return Optional.empty();
            }
        }
    }

    private static Optional<Refusal> refusal(Held held, BudgetReservation.Scope scope, String currency) {
        if (held == null) {
            return Optional.of(Refusal.of(RefusalReason.NO_RESERVATION));
        }
        if (!held.reservation().scope().equals(scope)) {
            return Optional.of(Refusal.of(RefusalReason.RESERVATION_SCOPE_MISMATCH));
        }
        if (!held.reservation().currency().equals(currency)) {
            return Optional.of(new Refusal(RefusalReason.CURRENCY_MISMATCH, held.reservation().currency() + " / "
                    + currency));
        }
        return Optional.empty();
    }

    private static Optional<Refusal> exhausted() {
        return Optional.of(Refusal.of(RefusalReason.RESERVATION_EXHAUSTED));
    }
}
