package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.coverage.CoverageReport;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.coverage.Scope;
import com.github.denrzv.repertorytranslator.domain.coverage.ScopeCoverage;
import java.util.Locale;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Renders a coverage report as a fixed-format table or as one JSON document, both deterministic. */
final class CoverageRenderer {

    static final String BASIS_NOTE = "Measures supplied labels as imported; a filled label says nothing about its"
            + " accuracy or review status.";
    private static final String NL = System.lineSeparator();
    private static final String NOT_APPLICABLE = "n/a";
    private static final String ROW_FORMAT = "%-28s %9s %9s %9s %11s %9s %10s %11s %8s %8s";

    private CoverageRenderer() {
    }

    static String json(CoverageReport report) {
        ObjectNode document = Json.object();
        document.put("basis", CoverageReport.BASIS);
        document.put("basisNote", BASIS_NOTE);
        document.set("snapshot", Json.snapshot(report.snapshot()));
        ArrayNode scopes = document.putArray("scopes");
        for (ScopeCoverage coverage : report.scopes()) {
            ObjectNode scope = scopes.addObject();
            scope.put("scope", coverage.scope().key());
            scope.put("chapterId", coverage.scope().chapterId());
            scope.put("name", coverage.scope().displayName());
            scope.put("rows", coverage.labels().rows());
            scope.put("suppliedLabels", coverage.labels().supplied());
            scope.put("gaps", coverage.labels().gaps());
            scope.put("gapCodePoints", coverage.labels().gapCodePoints());
            scope.put("completePaths", coverage.paths().complete());
            scope.put("unresolvedPaths", coverage.paths().unresolved());
            scope.put("quarantinedRows", coverage.quarantinedRows());
            ScopeCoverage.RemedyLinked linked = coverage.remedyLinked();
            if (linked == null) {
                scope.putNull("remedyLinkedRows");
                scope.putNull("remedyLinkedCompletePaths");
            } else {
                scope.put("remedyLinkedRows", linked.rows());
                scope.put("remedyLinkedCompletePaths", linked.completePaths());
            }
        }
        return Json.write(document);
    }

    static String text(CoverageReport report) {
        SnapshotInfo info = report.snapshot();
        StringBuilder text = new StringBuilder()
                .append("Coverage basis: ").append(CoverageReport.BASIS).append(". ").append(BASIS_NOTE).append(NL)
                .append("Snapshot: ").append(info.ref()).append(NL)
                .append("Input: ").append(info.input().fileName()).append(" (").append(info.input().size())
                .append(" bytes), ").append(info.source().structureKind()).append(", edition ")
                .append(info.registration().edition()).append(", license evidence ")
                .append(info.registration().licenseEvidence()).append(NL).append(NL)
                .append(String.format(Locale.ROOT, ROW_FORMAT, "Scope", "Rows", "Supplied", "Gaps", "Gap chars",
                        "Complete", "Unresolved", "Quarantined", "Linked", "Linked+").stripTrailing()).append(NL);
        for (ScopeCoverage coverage : report.scopes()) {
            ScopeCoverage.RemedyLinked linked = coverage.remedyLinked();
            text.append(String.format(Locale.ROOT, ROW_FORMAT, name(coverage.scope()), coverage.labels().rows(),
                    coverage.labels().supplied(), coverage.labels().gaps(), coverage.labels().gapCodePoints(),
                    coverage.paths().complete(), coverage.paths().unresolved(), coverage.quarantinedRows(),
                    linked == null ? NOT_APPLICABLE : Long.toString(linked.rows()),
                    linked == null ? NOT_APPLICABLE : Long.toString(linked.completePaths()))).append(NL);
        }
        return text.append(NL).append("Linked: rows with a resolved, eligible remedy link;"
                + " Linked+: those with a complete path.").append(NL).toString();
    }

    private static String name(Scope scope) {
        return switch (scope.key()) {
            case Scope.MAIN -> "Main (chapters 2-42)";
            case Scope.TOTAL -> "Total";
            case Scope.ALL -> "All rows";
            default -> "Chapter " + scope.chapterId()
                    + (scope.displayName() == null ? "" : " " + scope.displayName());
        };
    }
}
