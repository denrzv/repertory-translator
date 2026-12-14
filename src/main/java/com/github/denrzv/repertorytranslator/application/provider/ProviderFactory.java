package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;

/**
 * Creates the adapter of a provider under a settings file, or throws {@code InvalidRequest} when the file has no
 * section for it. Creating an adapter reads no credential and opens no connection.
 */
@FunctionalInterface
public interface ProviderFactory {

    TranslationProvider create(ProviderName provider, ProviderSettingsFile settings);
}
