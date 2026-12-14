package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;

/**
 * The provider-independent port, in two phases. {@code prepare} is deterministic and offline; {@code send}
 * transmits one prepared request at most once, never retries, never guesses identity and returns exactly one
 * outcome. An adapter instance is bound to one settings section and its fingerprint.
 */
public interface TranslationProvider {

    ProviderContract contract();

    ProviderSettings settings();

    /** The fingerprint of the bound settings under the bound dispatch settings. */
    String settingsFingerprint();

    /**
     * The serialized body size of a request as the builder must budget it, including DeepL's fixed
     * {@code glossary_id} allowance when the request applies a glossary.
     */
    long measure(ProviderRequest request);

    /**
     * The exact request to transmit. {@code glossary} is a verified DeepL glossary for the request's entry set, or
     * null. The result reports whether the final body exceeds the configured limit.
     */
    PreparedRequest prepare(ProviderRequest request, VerifiedGlossary glossary);

    /**
     * Sends a prepared request once under a consumed permit. The adapter checks the permit binding and destination
     * before it reads a credential. The mock accepts a null permit because it sends nothing.
     */
    ProviderOutcome send(PreparedRequest prepared, ConsumedPermit permit);
}
