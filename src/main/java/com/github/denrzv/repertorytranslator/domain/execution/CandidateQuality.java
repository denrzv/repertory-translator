package com.github.denrzv.repertorytranslator.domain.execution;

/**
 * The creation-time quality state of a translation candidate (run-execution "Candidate quality and immutability").
 * Staleness is a derived status, never a stored quality state.
 */
public enum CandidateQuality {
    /** A structurally valid provider result. */
    MACHINE_TRANSLATED,
    /** The original quality of reused memory evidence, preserved unchanged. */
    IMPORTED_UNVERIFIED,
    /** No valid result. */
    FAILED
}
