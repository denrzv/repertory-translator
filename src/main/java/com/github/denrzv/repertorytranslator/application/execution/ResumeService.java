package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.LongConsumer;

/**
 * Runs one mutating run command under the exclusive workspace lock for the run's duration (execute-translation-runs,
 * design D4). Resume verifies the stored context, requires a fresh translation-only opt-in for pending external work
 * and processes work sequentially; start stages and publishes one run while the lock is held.
 */
public final class ResumeService {

    private final WorkspaceMutation mutation;
    private final RunStorage runStorage;
    private final RunOrchestrator orchestrator;

    public ResumeService(WorkspaceMutation mutation, RunStorage runStorage, RunOrchestrator orchestrator) {
        this.mutation = Objects.requireNonNull(mutation, "mutation");
        this.runStorage = Objects.requireNonNull(runStorage, "runStorage");
        this.orchestrator = Objects.requireNonNull(orchestrator, "orchestrator");
    }

    /** The started run and the outcome of its first sequential execution pass. */
    public record StartedRun(RunOrchestrator.Started started, RunOrchestrator.ExecutionReport report) {
    }

    /** Starts and publishes a run while holding the workspace lock for the whole operation. */
    public RunOrchestrator.Started start(RunOrchestrator.StartRequest request) {
        Objects.requireNonNull(request, "request");
        return mutation.run(WorkspaceMutation.Target.existing(request.workspace()), runStorage::openRunForWrite,
                RunRepository::recoverAbandonedWork, (runs, lock) -> orchestrator.start(request));
    }

    /** Starts, notifies the published run ID, then executes its first sequential pass under one workspace lock. */
    public StartedRun startAndExecute(RunOrchestrator.StartRequest request, OptIn optIn,
            LongConsumer beforeExecute) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(beforeExecute, "beforeExecute");
        return mutation.run(WorkspaceMutation.Target.existing(request.workspace()), runStorage::openRunForWrite,
                RunRepository::recoverAbandonedWork, (runs, lock) -> {
                    RunOrchestrator.Started started = orchestrator.start(request);
                    beforeExecute.accept(started.runId());
                    RunOrchestrator.ExecutionReport report = orchestrator.resume(request.workspace(),
                            started.runId(), optIn);
                    return new StartedRun(started, report);
                });
    }

    /** Resumes a run while holding the workspace lock for the whole execution. */
    public RunOrchestrator.ExecutionReport resume(Path workspace, long runId, OptIn optIn) {
        Objects.requireNonNull(workspace, "workspace");
        return mutation.run(WorkspaceMutation.Target.existing(workspace), runStorage::openRunForWrite,
                RunRepository::recoverAbandonedWork, (runs, lock) -> orchestrator.resume(workspace, runId, optIn));
    }

    /** Reconciles one unresolved charge under the workspace lock for the whole operation. */
    public ReconcileService.Result reconcile(Path workspace, long runId, ReconcileService.Request request) {
        Objects.requireNonNull(workspace, "workspace");
        Objects.requireNonNull(request, "request");
        return mutation.run(WorkspaceMutation.Target.existing(workspace), runStorage::openRunForWrite,
                RunRepository::recoverAbandonedWork, (runs, lock) -> orchestrator.reconcile(workspace, runId, request));
    }
}
