package com.github.denrzv.repertorytranslator.domain.execution;

/** How a translation candidate was produced (run-execution "Candidate persistence and provenance"). */
public enum CandidateOrigin {
    /** Applied locally from reusable memory evidence; no external provider, request or attempt. */
    MEMORY,
    /** Produced by the deterministic mock provider. */
    MOCK,
    /** Produced by a real translation provider. */
    PROVIDER
}
