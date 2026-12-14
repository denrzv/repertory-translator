package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;

/**
 * DeepL glossary operations (design D4). Each operation is prepared deterministically from a request's glossary
 * entry set, so the gate can derive and bind its payload, and is sent once under its own consumed permit.
 */
public interface DeepLGlossaries {

    /** The glossary contract version, {@code deepl-glossary-v2}. */
    String contractVersion();

    /** {@code GLOSSARY_LOOKUP}: list the glossaries. */
    PreparedRequest prepareLookup(ProviderRequest request);

    /**
     * {@code GLOSSARY_ENTRIES}: retrieve one candidate's entries for the request's language pair.
     *
     * @throws IllegalArgumentException when the glossary ID is not a DeepL glossary ID
     */
    PreparedRequest prepareEntries(ProviderRequest request, String glossaryId);

    /** {@code GLOSSARY_CREATE}: create a glossary with the request's entry set as one dictionary. */
    PreparedRequest prepareCreate(ProviderRequest request);

    /** Sends a prepared glossary operation once; the binding is checked before the credential is read. */
    GlossaryReply send(PreparedRequest prepared, ConsumedPermit permit);
}
