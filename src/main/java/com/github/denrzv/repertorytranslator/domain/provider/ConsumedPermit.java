package com.github.denrzv.repertorytranslator.domain.provider;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A permit consumed atomically before transmission; created only by the permit registry. It authorizes at most one
 * transmission attempt: the adapter claims it at the final transmission boundary with {@link #claimTransmission()},
 * and every later claim of the same instance fails, whatever the first attempt's outcome. Equality is identity,
 * because two consumptions are never the same authorization.
 */
public final class ConsumedPermit {

    private final DispatchPermit permit;
    private final Instant consumedAt;
    private final AtomicBoolean transmissionClaimed = new AtomicBoolean();

    public ConsumedPermit(DispatchPermit permit, Instant consumedAt) {
        this.permit = Objects.requireNonNull(permit, "permit");
        this.consumedAt = Objects.requireNonNull(consumedAt, "consumedAt");
    }

    public DispatchPermit permit() {
        return permit;
    }

    public Instant consumedAt() {
        return consumedAt;
    }

    /** Claims the single transmission attempt; true for exactly one caller, atomically. */
    public boolean claimTransmission() {
        return transmissionClaimed.compareAndSet(false, true);
    }

    @Override
    public String toString() {
        return "ConsumedPermit[" + permit.permitId() + "]";
    }
}
