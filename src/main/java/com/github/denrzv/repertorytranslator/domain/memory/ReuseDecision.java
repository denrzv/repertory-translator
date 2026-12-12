package com.github.denrzv.repertorytranslator.domain.memory;

/** The reuse decision of a lookup. It describes evidence and context agreement, never accuracy or review. */
public enum ReuseDecision {
    REUSABLE,
    SUGGESTION,
    HINT,
    CONFLICT,
    NO_MATCH,
    QUARANTINED
}
