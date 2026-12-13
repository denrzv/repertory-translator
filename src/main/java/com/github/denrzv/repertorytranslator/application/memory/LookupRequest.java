package com.github.denrzv.repertorytranslator.application.memory;

import java.nio.file.Path;
import java.util.List;

/**
 * {@code repertory memory lookup}: dataset, optional snapshot and revision, whether all rows or only gaps are
 * selected, whether all scopes are selected, explicit row keys (which replace the row selection) and workspace.
 */
public record LookupRequest(String datasetId, String snapshot, Long revision, boolean allRows, boolean allScopes,
        List<String> rowKeys, Path workspace) {

    public LookupRequest {
        rowKeys = rowKeys == null ? List.of() : List.copyOf(rowKeys);
    }
}
