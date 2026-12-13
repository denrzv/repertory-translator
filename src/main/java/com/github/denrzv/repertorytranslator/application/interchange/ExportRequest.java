package com.github.denrzv.repertorytranslator.application.interchange;

import java.nio.file.Path;
import java.util.List;

/** {@code repertory memory export}. {@code narrowScope} is {@code dataset:<id>} or null. */
public record ExportRequest(Path output, List<String> sourceDatasets, String narrowScope, Path workspace) {

    public ExportRequest {
        sourceDatasets = List.copyOf(sourceDatasets);
    }
}
