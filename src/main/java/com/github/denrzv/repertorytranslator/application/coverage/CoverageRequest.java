package com.github.denrzv.repertorytranslator.application.coverage;

import java.nio.file.Path;

/** A coverage request; {@code snapshot} is an optional full snapshot reference. */
public record CoverageRequest(String datasetId, String snapshot, Path workspace) {
}
