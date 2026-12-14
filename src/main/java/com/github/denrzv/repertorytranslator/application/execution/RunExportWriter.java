package com.github.denrzv.repertorytranslator.application.execution;

import java.nio.file.Path;
import java.util.List;

/** Writes the deterministic successful-result JSONL file atomically without overwriting an existing file. */
public interface RunExportWriter {

    /** Writes the rows to a new file at {@code output} and returns its SHA-256. */
    String write(Path output, List<RunExportService.Candidate> candidates, Runnable beforePublish);
}
