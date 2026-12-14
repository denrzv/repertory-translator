package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.Destination;

/**
 * Where an adapter may connect. Production uses {@code OfficialDestinations}, which resolves every official
 * destination to itself and allows only the pinned official HTTPS hosts on port 443. Tests use a loopback policy.
 */
public interface DestinationPolicy {

    /** The destination an adapter prepares for an official provider destination. */
    Destination resolve(Destination official);

    /** Whether a request may be sent to {@code destination}. */
    boolean allows(Destination destination);
}
