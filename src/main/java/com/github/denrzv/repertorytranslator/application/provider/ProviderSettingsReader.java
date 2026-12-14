package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import java.nio.file.Path;

/** Reads a {@code repertory-provider-settings} file; an invalid file is rejected without echoing its content. */
public interface ProviderSettingsReader {

    ProviderSettingsFile read(Path file);
}
