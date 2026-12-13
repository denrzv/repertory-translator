package com.github.denrzv.repertorytranslator.application.coverage;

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
        DatasetId dataset = SnapshotSelection.dataset(request.datasetId());
        try (SnapshotQueries snapshots = queries.openForRead(request.workspace())) {
            SnapshotInfo snapshot = SnapshotSelection.select(dataset, request.snapshot(), snapshots.publishedSnapshots(dataset));
            List<CoverageRow> rows = new ArrayList<>();
            snapshots.forEachCoverageRow(snapshot.ref(), rows::add);
            return new CoverageReport(snapshot, new CoverageCalculator().calculate(rows,
                    snapshots.chapterNames(snapshot.ref()), snapshot.counts().remedyLinks() > 0));
        }
    }
}
