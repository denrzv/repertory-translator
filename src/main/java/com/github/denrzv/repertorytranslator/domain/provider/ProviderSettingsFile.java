package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Objects;
import java.util.Optional;

/**
 * A parsed {@code repertory-provider-settings} file, format version 1. The mock section always exists; the DeepL
 * and OpenAI sections are optional. Credentials never appear in it.
 */
public record ProviderSettingsFile(DispatchSettings dispatch, MockSettings mock, DeepLSettings deepl,
        OpenAiSettings openai) {

    public static final String FORMAT = "repertory-provider-settings";
    public static final int FORMAT_VERSION = 1;
    /** Built-in settings: the default dispatch section and the mock only. */
    public static final ProviderSettingsFile BUILT_IN = new ProviderSettingsFile(DispatchSettings.DEFAULT,
            new MockSettings(), null, null);

    public ProviderSettingsFile {
        dispatch = dispatch == null ? DispatchSettings.DEFAULT : dispatch;
        mock = mock == null ? new MockSettings() : mock;
    }

    /** The section of a provider, if present. */
    public Optional<ProviderSettings> section(ProviderName provider) {
        Objects.requireNonNull(provider, "provider");
        return Optional.ofNullable(switch (provider) {
            case MOCK -> mock;
            case DEEPL -> deepl;
            case OPENAI -> openai;
        });
    }
}
