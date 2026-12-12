package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceStatus;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import java.util.List;

/**
 * The outcome of a manual decision or its preview: the status before and after, the revision recorded (or read,
 * for a preview) and the default lookup rows whose result changes.
 */
public record DecisionResult(String evidenceId, DecisionKind kind, String reason, boolean preview, long revision,
        EvidenceStatus before, EvidenceStatus after, List<AffectedRow> affected) {

    /** A row whose decision, forms or dependencies change. */
    public record AffectedRow(String snapshotRef, String rowKey, MatchResult before, MatchResult after) {
    }

    public DecisionResult {
        affected = List.copyOf(affected);
    }
}
