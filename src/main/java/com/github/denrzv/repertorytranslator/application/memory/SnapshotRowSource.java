package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** Published snapshots and their rows in source order. {@code STAGING} snapshots are never visible. */
public interface SnapshotRowSource {

    /** Returns the published snapshots of {@code dataset}, ordered by reference. */
    List<SnapshotInfo> publishedSnapshots(DatasetId dataset);

    /** Returns every published snapshot, ordered by reference. */
    List<SnapshotInfo> allPublishedSnapshots();

    /** Returns the published snapshot with this reference, if any. */
    Optional<SnapshotInfo> publishedSnapshot(SnapshotRef ref);

    /** Streams the rows of a published snapshot in source order. */
    void forEachSourceRow(SnapshotRef ref, Consumer<SourceRow> consumer);
}
