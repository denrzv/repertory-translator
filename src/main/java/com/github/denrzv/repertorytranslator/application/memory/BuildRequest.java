package com.github.denrzv.repertorytranslator.application.memory;

import java.nio.file.Path;

/** {@code repertory memory build}: dataset, optional snapshot reference, scope selection and workspace. */
public record BuildRequest(String datasetId, String snapshot, boolean allScopes, Path workspace) {
}
