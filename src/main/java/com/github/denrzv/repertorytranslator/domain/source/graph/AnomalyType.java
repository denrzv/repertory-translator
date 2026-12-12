package com.github.denrzv.repertorytranslator.domain.source.graph;

/** A recoverable finding: the affected records are kept and quarantined, never repaired (design D14). */
public enum AnomalyType {
    MISSING_PARENT,
    AMBIGUOUS_PARENT,
    PARENT_OUT_OF_SCOPE,
    LEVEL_MISMATCH,
    CHAPTER_MISMATCH,
    DUPLICATE_NATIVE_ID,
    AMBIGUOUS_REFERENCE,
    MISSING_REFERENCE,
    GRADE_OUT_OF_RANGE;

    /** Returns the quarantine reason with the same name. */
    public QuarantineReason reason() {
        return QuarantineReason.valueOf(name());
    }
}
