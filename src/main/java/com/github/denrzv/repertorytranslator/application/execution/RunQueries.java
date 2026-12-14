package com.github.denrzv.repertorytranslator.application.execution;

import java.util.List;
import java.util.Optional;

/** Read-only run status and successful-candidate queries. Never modifies the workspace. */
public interface RunQueries extends AutoCloseable {

    /** Status and candidate rows read together in one short consistent read transaction. */
    record ExportData(RunStatusService.Status status, List<RunExportService.Candidate> candidates) {

        public ExportData {
            candidates = List.copyOf(candidates);
        }
    }

    Optional<RunStatusService.Status> status(long runId);

    Optional<ExportData> exportData(long runId);

    @Override
    void close();
}
