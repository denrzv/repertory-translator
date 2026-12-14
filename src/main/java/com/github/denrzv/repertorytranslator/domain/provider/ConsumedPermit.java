package com.github.denrzv.repertorytranslator.domain.provider;

import java.time.Instant;
import java.util.Objects;

/** A permit consumed atomically before transmission; created only by the permit registry. */
public record ConsumedPermit(DispatchPermit permit, Instant consumedAt) {

    public ConsumedPermit {
        Objects.requireNonNull(permit, "permit");
        Objects.requireNonNull(consumedAt, "consumedAt");
    }
}
