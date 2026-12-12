package com.github.denrzv.repertorytranslator.application.coverage;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.coverage.CoverageCalculator;
import com.github.denrzv.repertorytranslator.domain.coverage.CoverageRow;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.util.ArrayList;
import java.util.List;

/** Reports coverage of one published snapshot without modifying the workspace (design D11). */
public final class CoverageService {

    private final SnapshotQueriesFactory queries;

    public CoverageService(SnapshotQueriesFactory queries) {
        this.queries = queries;
    }

    public CoverageReport report(CoverageRequest request) {
        DatasetId dataset;
        try {
            dataset = new DatasetId(request.datasetId());
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest(e.getMessage(), e);
        }
        try (SnapshotQueries snapshots = queries.openForRead(request.workspace())) {
            SnapshotInfo snapshot = select(dataset, request.snapshot(), snapshots.publishedSnapshots(dataset));
            List<CoverageRow> rows = new ArrayList<>();
            snapshots.forEachCoverageRow(snapshot.ref(), rows::add);
            return new CoverageReport(snapshot, new CoverageCalculator().calculate(rows,
                    snapshots.chapterNames(snapshot.ref()), snapshot.counts().remedyLinks() > 0));
        }
    }

    private static SnapshotInfo select(DatasetId dataset, String reference, List<SnapshotInfo> published) {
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
