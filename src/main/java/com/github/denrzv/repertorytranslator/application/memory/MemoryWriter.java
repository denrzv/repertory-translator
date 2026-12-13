package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.memory.ContextKeys;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.InvalidationReason;

/**
 * Writes rows of one staging revision in batches of {@link #BATCH_SIZE}, each committed in its own short
 * transaction. Nothing is visible until the revision is published.
 */
public interface MemoryWriter {

    /** Rows per committed batch. */
    int BATCH_SIZE = 5_000;

    /** Inserts evidence and its keys. */
    void evidence(Evidence evidence, ContextKeys keys, String bundleSha256);

    /** Appends an assessment with the next per-evidence seq. */
    void assessment(String evidenceId, StoredEvidence.Assessment assessment);

    /** Appends a decision with the next per-evidence seq. */
    void decision(String evidenceId, StoredEvidence.Decision decision);

    /** Records that published evidence disagrees with the local snapshot it names (design D12). */
    void invalidation(String evidenceId, String snapshotRef, InvalidationReason reason);

    /** Commits pending rows. */
    void flush();
}
