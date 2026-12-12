package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.domain.source.Rights;
import java.util.Objects;

/** The registration metadata given at import. Edition and license evidence are "unknown" unless given. */
public record Registration(String edition, String licenseEvidence, Rights rights) {

    /** The value recorded when edition or license evidence is not given. */
    public static final String UNKNOWN = "unknown";

    public Registration {
        edition = edition == null ? UNKNOWN : edition;
        licenseEvidence = licenseEvidence == null ? UNKNOWN : licenseEvidence;
        Objects.requireNonNull(rights, "rights");
    }
}
