package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.execution.Run;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import java.util.List;
import java.util.Optional;

/**
 * Run writes under the workspace lock (execute-translation-runs, design D11). A run is staged together with its
 * immutable execution context, its work items are written in batches of at most {@value #BATCH_SIZE}, each in its
 * own short transaction, and the run is published in one short transaction.
 */
public interface RunRepository extends AutoCloseable {

    int BATCH_SIZE = 5_000;

    /** One published run with its immutable execution context. */
    record StoredRun(long runId, Run run, ExecutionContext context) {
    }

    /** Removes abandoned staging runs and all other abandoned staging work. */
    int recoverAbandonedWork();

    /** Inserts a {@code STAGING} run bound to {@code context} and returns its ID. */
    long stage(Run run, ExecutionContext context);

    /** Writes one batch of work items of a staging run in one transaction. */
    void writeWorkItems(long runId, List<WorkItem> items);

    /** Publishes a staging run in one transaction. */
    void publish(long runId);

    /**
     * Loads one published run, verifying the stored context digest type and the run-to-plan binding. A context or
     * plan mismatch is rejected; staging runs are never visible.
     */
    Optional<StoredRun> load(long runId);

    @Override
    void close();
}
