package com.github.denrzv.repertorytranslator.application.memory;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Revision-bounded reads (design D5). Every method sees only rows whose own revision is published and at or
 * before the given revision R, so later writes never change an answer at R.
 */
public interface MemoryQueries extends SnapshotRowSource, AutoCloseable {

    /** The greatest published revision, or 0 when there is none. */
    long latestPublishedRevision();

    /** The revision with this ID, if it exists (published or staging). */
    Optional<Revision> revision(long id);

    /** Evidence with any of the given key hashes. */
    List<StoredEvidence> evidenceByKeys(Collection<String> keyHashes, long revision);

    /** One evidence entry. */
    Optional<StoredEvidence> evidence(String evidenceId, long revision);

    /** Streams every evidence entry in ascending evidence ID order. */
    void forEachEvidence(long revision, Consumer<StoredEvidence> consumer);

    /** Every policy version of every dataset, ordered by dataset and version. */
    List<PolicyVersion> policies(long revision);

    @Override
    void close();
}
