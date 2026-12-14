package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.Credential;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.util.Optional;

/**
 * Provider credentials. The gate only asks whether one is {@link #present}; an adapter {@link #read}s the value
 * only after it has checked the permit binding, the destination and the transport, immediately before sending.
 */
public interface CredentialSource {

    /** Whether a non-empty credential exists for the provider. Never reveals the value. */
    boolean present(ProviderName provider);

    /** The credential, or empty when it is missing or empty. */
    Optional<Credential> read(ProviderName provider);
}
