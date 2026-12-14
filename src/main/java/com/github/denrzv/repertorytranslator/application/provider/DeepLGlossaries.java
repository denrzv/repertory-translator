package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;

/**
 * DeepL glossary operations (design D4). Each operation is prepared deterministically from a request's glossary
 * entry set, so the gate can derive and bind its payload.
 */
public interface DeepLGlossaries {

    /** {@code GLOSSARY_LOOKUP}: list the glossaries. */
    PreparedRequest prepareLookup(ProviderRequest request);

    /** {@code GLOSSARY_ENTRIES}: retrieve one candidate's entries for the request's language pair. */
    PreparedRequest prepareEntries(ProviderRequest request, String glossaryId);

    /** {@code GLOSSARY_CREATE}: create a glossary with the request's entry set as one dictionary. */
    PreparedRequest prepareCreate(ProviderRequest request);
}
