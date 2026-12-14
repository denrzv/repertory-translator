package com.github.denrzv.repertorytranslator.bootstrap;

import com.github.denrzv.repertorytranslator.adapter.out.deepl.DeepLProvider;
import com.github.denrzv.repertorytranslator.adapter.out.environment.EnvironmentCredentials;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.openai.OpenAiProvider;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.provider.ProviderCatalog;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import java.time.Clock;
import java.util.List;

/**
 * Creates provider adapters bound to the official destinations and the environment credential source. Creating one
 * reads no credential and opens no connection; the adapters read a credential only when sending.
 */
final class ProviderAdapters implements ProviderFactory {

    private final Clock clock;

    ProviderAdapters(Clock clock) {
        this.clock = clock;
    }

    static ProviderCatalog catalog(Clock clock) {
        return new ProviderCatalog(List.of(MockProvider.catalogEntry(), DeepLProvider.catalogEntry(),
                OpenAiProvider.catalogEntry()), new ProviderAdapters(clock));
    }

    @Override
    public TranslationProvider create(ProviderName provider, ProviderSettingsFile settings) {
        OfficialDestinations official = new OfficialDestinations();
        EnvironmentCredentials credentials = new EnvironmentCredentials();
        return switch (provider) {
            case MOCK -> new MockProvider(settings.dispatch());
            case DEEPL -> new DeepLProvider(section(settings.deepl(), provider), settings.dispatch(), official,
                    credentials, clock);
            case OPENAI -> new OpenAiProvider(section(settings.openai(), provider), settings.dispatch(), official,
                    credentials, clock);
        };
    }

    private static <T> T section(T section, ProviderName provider) {
        if (section == null) {
            throw new InvalidRequest("the settings file has no " + provider.id() + " section");
        }
        return section;
    }
}
