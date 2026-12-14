package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchPermit;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The single-use permits of this process (design D9). The gate registers each permit it issues; consumption is an
 * atomic compare-and-set, so exactly one caller proceeds with a permit, whatever happens afterwards. M4 keeps
 * permits in memory for the life of the process; persistence is M5's.
 */
public final class PermitRegistry {

    /** A consumed permit, or the {@code NOT_SENT} reason why none was consumed. */
    public record Consumption(ConsumedPermit consumed, String refusal) {
    }

    private record Entry(DispatchPermit permit, AtomicBoolean used) {
    }

    private final Map<String, Entry> permits = new ConcurrentHashMap<>();
    private final Clock clock;

    public PermitRegistry(Clock clock) {
        this.clock = clock;
    }

    void register(DispatchPermit permit) {
        if (permits.putIfAbsent(permit.permitId(), new Entry(permit, new AtomicBoolean())) != null) {
            throw new IllegalStateException("a permit ID was issued twice");
        }
    }

    /** Consumes a permit once: {@code NO_PERMIT} unless this registry issued exactly it, then single use. */
    public Consumption consume(DispatchPermit permit) {
        Entry entry = permit == null ? null : permits.get(permit.permitId());
        if (entry == null || !entry.permit().equals(permit)) {
            return new Consumption(null, OutcomeReason.NO_PERMIT);
        }
        if (!entry.used().compareAndSet(false, true)) {
            return new Consumption(null, OutcomeReason.PERMIT_ALREADY_USED);
        }
        return new Consumption(new ConsumedPermit(permit, clock.instant()), null);
    }
}
