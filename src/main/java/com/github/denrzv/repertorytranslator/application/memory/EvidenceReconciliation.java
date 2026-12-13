package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.application.importing.MemoryReconciliation;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import com.github.denrzv.repertorytranslator.domain.memory.InvalidationReason;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The one comparison of evidence with the local snapshot row it names (design D7, D12): provenance and context,
 * rights and scope, and the {@code tm-evidence-v1} assessment. Bundle import rejects a record that disagrees;
 * snapshot registration and build invalidate a stored entry that disagrees.
 */
public final class EvidenceReconciliation {

    private static final EvidenceFlagger RULE = new EvidenceFlagger();

    private EvidenceReconciliation() {
    }

    /** The authoritative local values of a published or staging snapshot. */
    public record LocalSnapshot(SnapshotRef ref, String sourceLanguage, Rights rights) {

        public static LocalSnapshot of(SnapshotInfo snapshot) {
            return new LocalSnapshot(snapshot.ref(), snapshot.source().sourceLanguage(),
                    snapshot.registration().rights());
        }
    }

    /** The flags {@code tm-evidence-v1} computes for a local row. */
    public static Set<EvidenceFlag> flagsOf(SourceRow row) {
        return RULE.assess(row.sourceText(), row.suppliedLabel(), row.quarantined());
    }

    /**
     * Compares evidence and its {@code tm-evidence-v1} flags ({@code null} without that assessment) with the local
     * row ({@code null} when the snapshot has no such row), and returns the first disagreement, if any.
     */
    public static Optional<InvalidationReason> compare(Evidence evidence, Set<EvidenceFlag> assessed,
            LocalSnapshot snapshot, SourceRow row) {
        if (row == null || Text.isBlank(row.suppliedLabel())) {
            return Optional.of(InvalidationReason.SOURCE_MISMATCH);
        }
        Evidence expected = BuildMemoryService.evidenceOf(snapshot.ref(), snapshot.sourceLanguage(), snapshot.rights(),
                row);
        if (!sameSource(expected, evidence)) {
            return Optional.of(InvalidationReason.SOURCE_MISMATCH);
        }
        if (!expected.rights().equals(evidence.rights())
                || !evidence.reuseScope().notBroaderThan(expected.reuseScope())) {
            return Optional.of(InvalidationReason.RIGHTS_MISMATCH);
        }
        if (assessed == null || !assessed.equals(flagsOf(row))) {
            return Optional.of(InvalidationReason.ASSESSMENT_MISMATCH);
        }
        return Optional.empty();
    }

    /** Compares stored evidence with the local row; see {@link #compare(Evidence, Set, LocalSnapshot, SourceRow)}. */
    public static Optional<InvalidationReason> compare(StoredEvidence stored, LocalSnapshot snapshot, SourceRow row) {
        Set<EvidenceFlag> assessed = stored.assessments().stream()
                .filter(a -> EvidenceFlagger.VERSION.equals(a.rule())).findFirst()
                .map(StoredEvidence.Assessment::flags).orElse(null);
        return compare(stored.evidence(), assessed, snapshot, row);
    }

    /**
     * Snapshot registration (design D12): compares every stored, not yet invalidated entry that names the staging
     * snapshot with its rows and stages an invalidation of each that disagrees under a staging {@code IMPORT}
     * revision. Returns that revision, or empty when none disagrees; on failure the staging revision is discarded.
     */
    public static Optional<MemoryReconciliation> stageForSnapshot(MemoryStore store, long snapshotId,
            LocalSnapshot snapshot) {
        long revision = store.latestPublishedRevision();
        Set<String> rowKeys = new HashSet<>();
        store.forEachEvidenceOfSnapshot(snapshot.ref(), revision, e -> {
            if (e.invalidation() == null) {
                rowKeys.add(e.evidence().location().rowKey());
            }
        });
        if (rowKeys.isEmpty()) {
            return Optional.empty();
        }
        Map<String, SourceRow> rows = new HashMap<>();
        store.forEachStagingSourceRow(snapshotId, row -> {
            if (rowKeys.contains(row.rowKey())) {
                rows.put(row.rowKey(), row);
            }
        });
        Staging staging = new Staging(store);
        try {
            store.forEachEvidenceOfSnapshot(snapshot.ref(), revision, e -> {
                if (e.invalidation() == null) {
                    compare(e, snapshot, rows.get(e.evidence().location().rowKey()))
                            .ifPresent(reason -> staging.invalidate(e.id(), snapshot.ref(), reason));
                }
            });
            return staging.finish();
        } catch (RuntimeException | Error e) {
            staging.discard(e);
            throw e;
        }
    }

    private static boolean sameSource(Evidence expected, Evidence actual) {
        return expected.evidenceId().equals(actual.evidenceId()) && expected.origin() == actual.origin()
                && expected.location().equals(actual.location()) && expected.content().equals(actual.content())
                && Objects.equals(expected.upstreamTag(), actual.upstreamTag());
    }

    /** A staging revision created on the first invalidation. */
    private static final class Staging {

        private final MemoryStore store;
        private MemoryWriter writer;
        private long revision;
        private long invalidated;

        Staging(MemoryStore store) {
            this.store = store;
        }

        void invalidate(String evidenceId, SnapshotRef ref, InvalidationReason reason) {
            if (writer == null) {
                revision = store.createStagingRevision(RevisionKind.IMPORT);
                writer = store.writer(revision);
            }
            writer.invalidation(evidenceId, ref.toString(), reason);
            invalidated++;
        }

        Optional<MemoryReconciliation> finish() {
            if (writer == null) {
                return Optional.empty();
            }
            writer.flush();
            return Optional.of(new MemoryReconciliation(revision, invalidated));
        }

        void discard(Throwable failure) {
            if (writer == null) {
                return;
            }
            try {
                store.discard(revision);
            } catch (RuntimeException e) {
                failure.addSuppressed(e);
            }
        }
    }
}
