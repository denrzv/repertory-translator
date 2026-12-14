package com.github.denrzv.repertorytranslator.application.execution;

import java.util.List;
import java.util.Optional;

/** Read-only run status and successful-candidate queries. Never modifies the workspace. */
public interface RunQueries extends AutoCloseable {

    Optional<RunStatusService.Status> status(long runId);

    List<RunExportService.Candidate> successfulCandidates(long runId);

    @Override
    void close();
}
