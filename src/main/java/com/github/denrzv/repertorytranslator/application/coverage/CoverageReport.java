package com.github.denrzv.repertorytranslator.application.coverage;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.coverage.ScopeCoverage;
import java.util.List;

/** Coverage of one published snapshot, by scope in report order. The basis is always supplied labels. */
public record CoverageReport(SnapshotInfo snapshot, List<ScopeCoverage> scopes) {

    /** The basis of every M1 report: supplied labels as imported, with no claim about accuracy or review. */
    public static final String BASIS = "SUPPLIED";

    public CoverageReport {
        scopes = List.copyOf(scopes);
    }
}
