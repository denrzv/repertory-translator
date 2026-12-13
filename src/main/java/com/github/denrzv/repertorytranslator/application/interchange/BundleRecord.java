package com.github.denrzv.repertorytranslator.application.interchange;

import com.github.denrzv.repertorytranslator.application.memory.StoredEvidence;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * One bundle record: an evidence entry with its assessments and decisions in per-entry sequence order. Revision
 * IDs, local decision sources and the digest of a bundle the entry came from are local and never travel.
 */
public record BundleRecord(Evidence evidence, List<Assessment> assessments, List<Decision> decisions) {

    /** The quality state of every evidence entry in M2. */
    public static final String QUALITY = "IMPORTED_UNVERIFIED";

    /** The automatic flags of one rule version. */
    public record Assessment(String rule, Set<EvidenceFlag> flags) {

        public Assessment {
            flags = flags.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(flags));
        }
    }

    /** One manual decision with its recorded time. */
    public record Decision(DecisionKind kind, String reason, String decidedAt) {
    }

    public BundleRecord {
        assessments = List.copyOf(assessments);
        decisions = List.copyOf(decisions);
    }

    /** The record of stored evidence as seen at one revision. */
    public static BundleRecord of(StoredEvidence stored) {
        return new BundleRecord(stored.evidence(),
                stored.assessments().stream().map(a -> new Assessment(a.rule(), a.flags())).toList(),
                stored.decisions().stream().map(d -> new Decision(d.kind(), d.reason(), d.decidedAt())).toList());
    }

    /** Returns this record with another evidence entry, keeping the history. */
    public BundleRecord withEvidence(Evidence other) {
        return new BundleRecord(other, assessments, decisions);
    }
}
