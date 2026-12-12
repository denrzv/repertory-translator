package com.github.denrzv.repertorytranslator.domain.source.graph;

/** Why a row or remedy link is not eligible for automated processing. */
public enum QuarantineReason {
    AMBIGUOUS_PARENT,
    AMBIGUOUS_REFERENCE,
    ANCESTOR_QUARANTINED,
    CHAPTER_MISMATCH,
    DUPLICATE_NATIVE_ID,
    GRADE_OUT_OF_RANGE,
    LEVEL_MISMATCH,
    MISSING_PARENT,
    MISSING_REFERENCE,
    PARENT_OUT_OF_SCOPE
}
