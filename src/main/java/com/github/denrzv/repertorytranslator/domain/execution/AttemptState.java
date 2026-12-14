package com.github.denrzv.repertorytranslator.domain.execution;

/** The persisted state of an attempt (run-execution "Work item and attempt states"). */
public enum AttemptState {
    IN_FLIGHT,
    SUCCEEDED,
    FAILED,
    /** A transient outcome that may be retried with a new attempt and permit. */
    RETRYABLE,
    /** An ambiguous outcome held for owner reconciliation. */
    UNRESOLVED
}
