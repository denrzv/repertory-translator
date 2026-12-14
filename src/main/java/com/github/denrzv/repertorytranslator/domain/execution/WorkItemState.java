package com.github.denrzv.repertorytranslator.domain.execution;

/** The persisted state of a work item (run-execution "Work item and attempt states"). */
public enum WorkItemState {
    PENDING,
    IN_FLIGHT,
    /** A retryable attempt ended and a retry is scheduled; the work item is not terminal. */
    RETRY_WAIT,
    SUCCEEDED,
    FAILED,
    /** An unknown outcome held for owner reconciliation. */
    UNRESOLVED,
    /** The item's inputs changed after the context was built. */
    STALE
}
