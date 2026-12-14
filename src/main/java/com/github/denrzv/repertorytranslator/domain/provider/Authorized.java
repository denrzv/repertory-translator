package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Objects;

/**
 * A prepared request and the permit the gate issued for it, with the opt-in it was issued under for send-time
 * revalidation. Only the dispatch gate creates it.
 */
public record Authorized(PreparedRequest prepared, DispatchPermit permit, OptIn optIn) {

    public Authorized {
        Objects.requireNonNull(prepared, "prepared");
        Objects.requireNonNull(permit, "permit");
        Objects.requireNonNull(optIn, "optIn");
    }
}
