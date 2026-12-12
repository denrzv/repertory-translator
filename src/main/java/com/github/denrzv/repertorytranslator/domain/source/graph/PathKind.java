package com.github.denrzv.repertorytranslator.domain.source.graph;

/** The kind of a derived rubric path. */
public enum PathKind {
    /** Every parent link from the root to the row is resolved. */
    RESOLVED,
    /** The row's own or an ancestor's parent link is unresolved; there is no depth or digest. */
    UNRESOLVED,
    /** A flat full-path row with no parent rows. */
    FLAT
}
