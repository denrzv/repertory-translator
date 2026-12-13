package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.memory.ContextKeys;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceStatus;
import com.github.denrzv.repertorytranslator.domain.memory.InvalidationReason;
import com.github.denrzv.repertorytranslator.domain.memory.MatchEvidence;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Evidence as seen at a revision R: the entry, its stored keys, its assessments and decisions of published
 * revisions at or before R, each in per-evidence {@code seq} order, and its invalidation at or before R, or null.
 */
public record StoredEvidence(Evidence evidence, long revision, ContextKeys keys, List<Assessment> assessments,
        List<Decision> decisions, Invalidation invalidation) {

    /** The recorded disagreement of the entry with its local snapshot (design D12). */
    public record Invalidation(long revision, String snapshotRef, InvalidationReason reason) {
    }

    /** The automatic flags of one evidence rule version. */
    public record Assessment(String rule, int seq, long revision, Set<EvidenceFlag> flags) {

        public Assessment {
            flags = flags.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(flags));
        }
    }

    /** One manual decision. {@code source} is {@code LOCAL} or {@code BUNDLE}. */
    public record Decision(int seq, DecisionKind kind, String reason, String decidedAt, long revision,
            String source) {
    }

    public StoredEvidence {
        assessments = List.copyOf(assessments);
        decisions = List.copyOf(decisions);
    }

    public String id() {
        return evidence.evidenceId();
    }

    /** The flags of the most recently recorded assessment (greatest revision, then seq), or none. */
    public Set<EvidenceFlag> autoFlags() {
        return assessments.stream()
                .max(Comparator.comparingLong(Assessment::revision).thenComparingInt(Assessment::seq))
                .map(a -> a.flags().isEmpty() ? EnumSet.noneOf(EvidenceFlag.class) : EnumSet.copyOf(a.flags()))
                .orElseGet(() -> EnumSet.noneOf(EvidenceFlag.class));
    }

    /** The effective status by status replay. */
    public EvidenceStatus status() {
        return statusWith(decisions.stream().map(Decision::kind).toList());
    }

    /**
     * The effective status after replaying {@code decisionKinds}. It fails closed: an invalidated entry, or one
     * without any assessment, is {@code INVALIDATED} whatever its decisions.
     */
    public EvidenceStatus statusWith(List<DecisionKind> decisionKinds) {
        if (invalidation != null || assessments.isEmpty()) {
            return EvidenceStatus.INVALIDATED;
        }
        return EvidenceStatus.replay(autoFlags(), decisionKinds);
    }

    /** The resolver's view with the effective status, or with {@code override} when it is not null. */
    public MatchEvidence toMatch(EvidenceStatus override) {
        return evidence.toMatch(override == null ? status() : override, keys);
    }
}
