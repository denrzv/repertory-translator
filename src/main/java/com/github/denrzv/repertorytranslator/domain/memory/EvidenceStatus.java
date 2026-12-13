package com.github.denrzv.repertorytranslator.domain.memory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Effective evidence status, ordered by severity: {@code ACTIVE} < {@code FLAGGED} < {@code REJECTED} <
 * {@code INVALIDATED}. It is computed, never stored (design D3). {@code INVALIDATED} is never produced by replay:
 * it marks evidence that disagrees with its local snapshot or has no assessment, and no decision lifts it.
 */
public enum EvidenceStatus {
    ACTIVE,
    FLAGGED,
    REJECTED,
    INVALIDATED;

    /** Returns the status implied by automatic flags alone. */
    public static EvidenceStatus automatic(Set<EvidenceFlag> flags) {
        return flags.isEmpty() ? ACTIVE : FLAGGED;
    }

    /** Returns the effective status after replaying {@code decisions} in order over the automatic flags. */
    public static EvidenceStatus replay(Set<EvidenceFlag> flags, List<DecisionKind> decisions) {
        List<EvidenceStatus> steps = steps(flags, decisions);
        return steps.isEmpty() ? automatic(flags) : steps.getLast();
    }

    /**
     * Returns the effective status after each decision: {@code REJECT} sets the manual status to {@code REJECTED};
     * {@code FLAG} raises it to {@code FLAGGED} but never lowers {@code REJECTED}; {@code CLEAR} removes it.
     */
    public static List<EvidenceStatus> steps(Set<EvidenceFlag> flags, List<DecisionKind> decisions) {
        EvidenceStatus automatic = automatic(flags);
        EvidenceStatus manual = ACTIVE;
        List<EvidenceStatus> steps = new ArrayList<>(decisions.size());
        for (DecisionKind decision : decisions) {
            manual = switch (decision) {
                case REJECT -> REJECTED;
                case FLAG -> max(manual, FLAGGED);
                case CLEAR -> ACTIVE;
            };
            steps.add(max(automatic, manual));
        }
        return steps;
    }

    /** Returns true for {@code ACTIVE}. */
    public boolean usable() {
        return this == ACTIVE;
    }

    private static EvidenceStatus max(EvidenceStatus a, EvidenceStatus b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
