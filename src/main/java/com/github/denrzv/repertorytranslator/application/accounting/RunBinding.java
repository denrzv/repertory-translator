package com.github.denrzv.repertorytranslator.application.accounting;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.util.Objects;

/**
 * The persisted, immutable run binding of an attempt: the published plan id and digest, provider, contract
 * version, redacted settings and fingerprint, and the pinned pricing profile digest and JSON. Outcome provenance
 * and settlement pricing are validated against these stored values, never against caller-supplied values.
 */
public record RunBinding(long planId, String planDigest, ProviderName provider, String contractVersion,
        String settingsFingerprint, String settingsJson, String profileDigest, String planProfileSha256,
        String planProfileJson) {

    public RunBinding {
        if (planId < 1) {
            throw new IllegalArgumentException("planId must be at least 1");
        }
        Objects.requireNonNull(planDigest, "planDigest");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(contractVersion, "contractVersion");
        Objects.requireNonNull(settingsFingerprint, "settingsFingerprint");
        Objects.requireNonNull(settingsJson, "settingsJson");
    }
}
