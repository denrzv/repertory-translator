package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.domain.execution.Attempt;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptState;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Transaction-bound run writes and reads (execute-translation-runs, design D5/D11). No method commits or rolls
 * back; the caller owns the short transaction. Attempts are inserted with their full operation-specific binding
 * and outcomes are recorded idempotently for an identical replay and conflict-refusing otherwise.
 */
public interface RunTransactionRepository {

    /** One persisted attempt with its full binding, read back on the transaction. */
    record StoredAttempt(AttemptRef ref, AttemptState state, String requestId, String reservationId,
            String contractVersion, String settingsFingerprint, String payloadDigest, FailureKind failureKind,
            String reason, BillingCertainty billingCertainty, int retryCount, Instant nextRetryTime,
            String providerRequestId, String traceId) {
    }

    /** The outcome fields written to an attempt after the response. */
    record AttemptOutcome(AttemptState state, FailureKind failureKind, String reason,
            BillingCertainty billingCertainty, Instant nextRetryTime, String providerRequestId, String traceId) {
    }

    /**
     * Verifies the staged work-item membership exactly matches {@code expectedItems}, then publishes the staging
     * run in this transaction. Any missing, extra or altered item refuses publication.
     */
    void publish(long runId, List<WorkItem> expectedItems);

    /** The next attempt sequence of a work item and operation. */
    int nextAttemptSequence(long runId, int position, Operation operation);

    /** Inserts an {@code IN_FLIGHT} attempt bound to its request, operation, contract, fingerprint and payload. */
    void insertAttempt(AttemptRef ref, Attempt attempt);

    /** Reads one attempt, including its outcome fields. */
    Optional<StoredAttempt> attempt(AttemptRef ref);

    /**
     * Records an attempt outcome on an {@code IN_FLIGHT} attempt. Repeating the identical outcome is a no-op; a
     * different outcome for an already-recorded attempt is refused.
     */
    void recordAttemptOutcome(AttemptRef ref, AttemptOutcome outcome);

    /**
     * Marks an {@code UNRESOLVED} attempt {@code FAILED} after owner reconciliation, preserving its recorded
     * failure kind and reason. A {@code SUCCEEDED} or {@code FAILED} attempt is preserved unchanged.
     */
    void reconcileAttempt(AttemptRef ref);

    /**
     * Moves a work item from {@code expectedFrom} to {@code to} with its terminal reason. Repeating the identical
     * target state and reason is a no-op; any other current state is refused.
     */
    void transitionWorkItem(long runId, int position, WorkItemState expectedFrom, WorkItemState to,
            String terminalReason);

    /** Every work item of the run in position order. */
    List<WorkItem> workItems(long runId);

    /** One work item by its identity, without loading the run's other work items. */
    Optional<WorkItem> workItem(long runId, int position);

    /** Pending {@code DISPATCH} work items of the run in plan order, reading only those rows. */
    List<WorkItem> pendingDispatchWorkItems(long runId);

    /** Every pending work item of the run in plan order. */
    List<WorkItem> pendingWorkItems(long runId);

    /** Attempts of the run still marked {@code IN_FLIGHT}, in plan order. */
    List<AttemptRef> inFlightAttempts(long runId);

    /** Whether any work item of the run is {@code UNRESOLVED}. */
    boolean hasUnresolvedWorkItem(long runId);

    /** Whether any attempt of the run has an outstanding ledger hold without a resolution, regardless of state. */
    boolean hasOutstandingHold(long runId);

    /** Whether any work item of the run is not terminal ({@code SUCCEEDED}, {@code FAILED} or {@code STALE}). */
    boolean hasNonTerminalWorkItem(long runId);

    /** The persisted run state, read as one indexed row. */
    RunState runState(long runId);

    /** Updates the published run state. */
    void updateRunState(long runId, RunState state);

    /** The ID of a published snapshot by its reference. */
    long snapshotId(String snapshotRef);
}
