package com.github.denrzv.repertorytranslator.application.importing;

import java.nio.file.Path;
import java.util.List;

/** An import as requested on the command line; values are validated by the service. */
public record ImportRequest(String adapterId, String datasetId, Path input, Path workspace, String edition,
        String licenseEvidence, List<String> rights) {

    public ImportRequest {
        rights = rights == null ? List.of() : List.copyOf(rights);
    }
}
