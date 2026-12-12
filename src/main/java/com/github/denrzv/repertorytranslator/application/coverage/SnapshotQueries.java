package com.github.denrzv.repertorytranslator.application.coverage;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.coverage.CoverageRow;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Read-only queries over published snapshots. {@code STAGING} data is never visible. */
public interface SnapshotQueries extends AutoCloseable {

    /** Returns the published snapshots of {@code dataset}, ordered by reference. */
    List<SnapshotInfo> publishedSnapshots(DatasetId dataset);

    /** Streams the coverage facts of every row of a published snapshot. */
    void forEachCoverageRow(SnapshotRef ref, Consumer<CoverageRow> consumer);

    /** Returns chapter display names by native chapter ID. */
    Map<String, String> chapterNames(SnapshotRef ref);

    @Override
    void close();
}
