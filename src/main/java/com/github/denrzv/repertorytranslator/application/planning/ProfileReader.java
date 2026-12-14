package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import java.nio.file.Path;

/** Reads an estimate profile file, read-only and strictly. */
public interface ProfileReader {

    /** A validated profile with the SHA-256 of the bytes read and its canonical JSON. */
    record LoadedProfile(EstimateProfile profile, String sha256, String canonicalJson) {
    }

    /**
     * @throws com.github.denrzv.repertorytranslator.application.importing.InvalidRequest when the file does not
     *     exist (exit code 2)
     * @throws com.github.denrzv.repertorytranslator.application.importing.InputRejected when it is malformed (exit
     *     code 3)
     */
    LoadedProfile read(Path file);

    /**
     * Parses the canonical profile JSON pinned with a stored plan, with the same strict rules.
     *
     * @throws com.github.denrzv.repertorytranslator.application.importing.InputRejected when it is malformed
     */
    LoadedProfile parse(String canonicalJson);
}
