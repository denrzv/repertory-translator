package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.application.provider.DestinationPolicy;
import com.github.denrzv.repertorytranslator.domain.provider.Destination;

/**
 * A test-only destination policy: official destinations resolve to plain HTTP on a loopback port with the same
 * path and query, and only that port is allowed. Production code must never contain such a policy.
 */
public final class LoopbackDestinations implements DestinationPolicy {

    public static final String LOOPBACK = "127.0.0.1";
    private final int port;

    public LoopbackDestinations(int port) {
        this.port = port;
    }

    @Override
    public Destination resolve(Destination official) {
        return new Destination("http", LOOPBACK, port, official.path(), official.query());
    }

    @Override
    public boolean allows(Destination destination) {
        return "http".equals(destination.scheme()) && LOOPBACK.equals(destination.host())
                && destination.port() == port;
    }
}
