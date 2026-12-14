package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import java.nio.file.Path;

/** Reads and canonically encodes a {@code repertory-provider-settings} file without credentials. */
public interface ProviderSettingsReader {

    ProviderSettingsFile read(Path file);

    /**
     * Parses the redacted provider settings pinned with a run, with the same strict rules.
     *
     * @throws com.github.denrzv.repertorytranslator.application.importing.InputRejected when it is malformed
     */
    ProviderSettingsFile parse(String canonicalJson);

    /**
     * Encodes the complete effective, redacted settings with every default resolved and no credentials, in the
     * fixed field order accepted by {@link #parse(String)}. Parsing the result restores equal settings and the same
     * settings fingerprint.
     */
    String canonicalJson(ProviderSettingsFile settings);
}
