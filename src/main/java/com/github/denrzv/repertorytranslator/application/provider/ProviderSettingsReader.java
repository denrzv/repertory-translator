package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import java.nio.file.Path;

/** Reads a {@code repertory-provider-settings} file; an invalid file is rejected without echoing its content. */
public interface ProviderSettingsReader {

    ProviderSettingsFile read(Path file);

    /**
     * Parses the redacted provider settings pinned with a run, with the same strict rules.
     *
     * @throws com.github.denrzv.repertorytranslator.application.importing.InputRejected when it is malformed
     */
    ProviderSettingsFile parse(String canonicalJson);
}
