package com.github.denrzv.repertorytranslator.application.coverage;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.util.List;

/** Selects one published snapshot of a dataset, as {@code repertory coverage} does, with its diagnostics. */
public final class SnapshotSelection {

    private SnapshotSelection() {
    }

    /** Parses a dataset ID option. */
    public static DatasetId dataset(String datasetId) {
        try {
            return new DatasetId(datasetId);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest(e.getMessage(), e);
        }
    }

    /**
     * Returns the snapshot named by {@code reference}, or the only published snapshot.
     *
     * @throws InvalidRequest for an unknown reference, a dataset without snapshots or several snapshots without a
     *     reference
     */
    public static SnapshotInfo select(DatasetId dataset, String reference, List<SnapshotInfo> published) {
        String available = published.isEmpty() ? "none"
                : String.join(", ", published.stream().map(s -> s.ref().toString()).toList());
        if (reference != null) {
            return published.stream().filter(s -> s.ref().toString().equals(reference)).findFirst()
                    .orElseThrow(() -> new InvalidRequest("unknown snapshot for dataset " + dataset
                            + "; available snapshots: " + available));
        }
        if (published.size() == 1) {
            return published.getFirst();
        }
        if (published.isEmpty()) {
            throw new InvalidRequest("unknown dataset " + dataset + ": it has no published snapshots");
        }
        throw new InvalidRequest("dataset " + dataset + " has several snapshots; choose one with --snapshot: "
                + available);
    }
}
