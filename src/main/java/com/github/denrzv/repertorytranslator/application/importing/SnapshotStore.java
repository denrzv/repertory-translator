package com.github.denrzv.repertorytranslator.application.importing;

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

    /** Publishes a staging snapshot in one short transaction. */
    void publish(long snapshotId, SourceDescription description, String contentDigest, SnapshotCounts counts);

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
