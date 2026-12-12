package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.util.List;

/**
 * The derived path of one row. For {@code RESOLVED} rows, {@code depth} is 0 at a root and {@code ancestors}
 * lists the row keys from the root to the parent. {@code UNRESOLVED} and {@code FLAT} rows have no depth,
 * ancestors or digest; {@code parentRowKey} is the resolved parent, if any.
 */
public record RubricPath(RowKey rowKey, PathKind kind, Lineage lineage, String pathDigest,
        AnomalyType unresolvedReason, Quarantine quarantine) {

    /** Parent, depth and ancestors of a row. */
    public record Lineage(RowKey parentRowKey, Integer depth, List<RowKey> ancestors) {

        /** No parent and no depth. */
        public static final Lineage NONE = new Lineage(null, null, List.of());

        public Lineage {
            ancestors = List.copyOf(ancestors);
        }
    }
}
