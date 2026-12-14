package com.github.denrzv.repertorytranslator.domain.execution;

/** The persisted state of a run (run-execution "Run states"). */
public enum RunState {
    /** Work remains, or the run was interrupted and is resumable. */
    ACTIVE,
    /** Every work item is terminal and every charge is reconciled. */
    COMPLETED,
    /** At least one attempt is held for owner reconciliation. */
    UNRESOLVED
}
