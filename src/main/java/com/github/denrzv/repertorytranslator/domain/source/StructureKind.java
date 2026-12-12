package com.github.denrzv.repertorytranslator.domain.source;

/** How a source expresses its hierarchy. */
public enum StructureKind {
    /** Rows reference their parent by native ID. */
    EXPLICIT_PARENT,
    /** Each row holds its complete display path; there are no parent rows. */
    FLAT_PATH
}
