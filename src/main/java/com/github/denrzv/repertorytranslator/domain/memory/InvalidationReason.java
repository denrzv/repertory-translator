package com.github.denrzv.repertorytranslator.domain.memory;

/**
 * Why stored evidence disagrees with the local snapshot it names (translation-memory design D12). Declared in
 * the order the reconciliation checks them; the first disagreement found is recorded.
 */
public enum InvalidationReason {
    /** The row is missing or unlabeled, or provenance, context, label or tag differ. */
    SOURCE_MISMATCH,
    /** The rights differ, or the scope is broader than the local rights allow. */
    RIGHTS_MISMATCH,
    /** The {@code tm-evidence-v1} assessment is missing or differs from the flags computed for the row. */
    ASSESSMENT_MISMATCH
}
