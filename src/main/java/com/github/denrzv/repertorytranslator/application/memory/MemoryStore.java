package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.EvidencePolicy;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** The memory store used under the workspace lock. It can also read, on the same connection. */
public interface MemoryStore extends MemoryQueries {

    /**
     * Removes abandoned {@code STAGING} snapshots and {@code STAGING} memory revisions with their rows, joining
     * every delete on the owner's staging status, and returns how many owners were removed.
     */
    int recoverAbandonedWork();

    /** Creates a staging revision and returns its ID. IDs are never reused. */
    long createStagingRevision(RevisionKind kind);

    /** The batched writer of a staging revision. */
    MemoryWriter writer(long revision);

    /** Publishes a staging revision with its summary counts in one short transaction. */
    void publish(long revision, Map<String, Long> summary);

    /** Deletes a staging revision and its rows; a published revision is never modified. */
    void discard(long revision);

    /** Returns which of the given IDs exist in any published revision. */
    Set<String> existingIds(Collection<String> evidenceIds);

    /** Evidence with the given IDs as seen at R, in ascending ID order; unknown IDs are left out. */
    List<StoredEvidence> evidenceByIds(Collection<String> evidenceIds, long revision);

    /** Streams, in ascending ID order, every entry at R whose snapshot reference is {@code ref}. */
    void forEachEvidenceOfSnapshot(SnapshotRef ref, long revision, Consumer<StoredEvidence> consumer);

    /** Streams the rows of a staging snapshot by internal ID in source order, as {@link #forEachSourceRow}. */
    void forEachStagingSourceRow(long snapshotId, Consumer<SourceRow> consumer);

    /** Returns, for existing IDs, the IDs that already have an assessment under {@code rule}. */
    Map<String, StoredEvidence.Assessment> assessments(Collection<String> evidenceIds, String rule);

    /** Appends a manual decision with a new published {@code DECISION} revision in one transaction. */
    long appendDecision(String evidenceId, DecisionKind kind, String reason);

    /** Appends the next policy version of a dataset with a new published {@code POLICY} revision. */
    long appendPolicy(DatasetId dataset, EvidencePolicy policy, String reason);
}
