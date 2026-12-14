package com.github.denrzv.repertorytranslator.domain.execution;

import java.util.Objects;

/**
 * One unit of run work, in plan order (run-execution "Work items from the execution context"). {@code targetId}
 * names a request ID for {@code DISPATCH}, an effective input ID for {@code APPLY}, or a row key for the other
 * kinds. Categories are disjoint: every scheduled plan item belongs to exactly one work item or unmatched record.
 */
public record WorkItem(int position, WorkItemKind kind, String targetId, WorkItemState state) {

    public WorkItem {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(state, "state");
        if (position < 1) {
            throw new IllegalArgumentException("position must be at least 1");
        }
    }
}
