package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import java.math.BigDecimal;
import java.util.Optional;

/**
 * Scoped budget reservations (design D9, condition 8). M4 ships no production implementation; tests and the live
 * smoke test supply an in-memory one.
 */
public interface ReservationLedger {

    /**
     * Reports why {@code amount} could not be consumed now, without consuming it: {@code NO_RESERVATION},
     * {@code RESERVATION_SCOPE_MISMATCH}, {@code CURRENCY_MISMATCH} or {@code RESERVATION_EXHAUSTED}.
     */
    Optional<Refusal> check(String reservationId, BudgetReservation.Scope scope, String currency, BigDecimal amount);

    /**
     * Atomically consumes {@code amount} from the reservation's unused amount, or reports why not and changes
     * nothing. Concurrent consumptions never take more than the reserved amount in total.
     */
    Optional<Refusal> consume(String reservationId, BudgetReservation.Scope scope, String currency, BigDecimal amount);
}
