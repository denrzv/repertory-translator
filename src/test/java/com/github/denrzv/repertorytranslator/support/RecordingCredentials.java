package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.application.provider.CredentialSource;
import com.github.denrzv.repertorytranslator.domain.provider.Credential;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/** A test-only credential source with a synthetic value that records every read. */
public final class RecordingCredentials implements CredentialSource {

    /** A synthetic value that matches no credential format. */
    public static final String VALUE = "synthetic-credential-sentinel";

    private final AtomicInteger reads = new AtomicInteger();
    private final boolean present;

    public RecordingCredentials(boolean present) {
        this.present = present;
    }

    public RecordingCredentials() {
        this(true);
    }

    public int reads() {
        return reads.get();
    }

    @Override
    public boolean present(ProviderName provider) {
        return present;
    }

    @Override
    public Optional<Credential> read(ProviderName provider) {
        reads.incrementAndGet();
        return present ? Optional.of(new Credential(VALUE)) : Optional.empty();
    }
}
