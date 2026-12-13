package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import java.util.Optional;

/** The workspace store used by imports. It is opened only while the workspace lock is held. */
public interface SnapshotStore extends AutoCloseable {

    /**
     * Deletes abandoned {@code STAGING} snapshots and {@code STAGING} memory revisions with their rows, in batches,
     * and returns how many snapshots were removed.
     */
    int removeAbandonedStaging();

    /** Returns the published snapshot with this identity, if any. */
    Optional<SnapshotInfo> findPublished(SnapshotRef ref);

    /** Inserts a {@code STAGING} snapshot and returns its internal ID. */
    long createStaging(SnapshotRef ref, SnapshotInfo.Input input, Registration registration);

    /** Returns the batched writer of a staging snapshot. */
    StagingWriter writer(long snapshotId);

    /** Computes the {@code canon-v1} content digest of a staging snapshot from its stored rows. */
    String contentDigest(long snapshotId, ContentHeader header);

    /**
     * Compares stored memory evidence that names this staging snapshot with its rows, and stages, in batches under
     * a staging memory revision, an invalidation of each entry that disagrees (translation-memory design D12).
     * Returns that revision, or empty when no entry disagrees (then nothing is staged).
     */
    Optional<MemoryReconciliation> stageEvidenceReconciliation(long snapshotId, SnapshotRef ref,
            String sourceLanguage, Rights rights);

    /**
     * Publishes a staging snapshot in one short transaction, together with the staged memory reconciliation when
     * one is given, so both become visible at once or neither does.
     */
    void publish(long snapshotId, SourceDescription description, String contentDigest, SnapshotCounts counts,
            Optional<MemoryReconciliation> reconciliation);

    /** Deletes a staging memory revision and its rows; a published revision is never modified. */
    void discardMemoryRevision(long revision);

    /**
     * Deletes a staging snapshot and its rows in batches. The status is checked before anything is deleted: a
     * missing snapshot is a no-op, and a published one is never modified.
     *
     * @throws IllegalStateException when the snapshot is not {@code STAGING}
     */
    void discard(long snapshotId);

    @Override
    void close();
}
