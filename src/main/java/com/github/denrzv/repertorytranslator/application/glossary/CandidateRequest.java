package com.github.denrzv.repertorytranslator.application.glossary;

import java.nio.file.Path;

/** {@code repertory glossary candidates}. */
public record CandidateRequest(String datasetId, String snapshot, boolean allScopes, int minFrequency, int maxWords,
        int limit, Path workspace) {
}
