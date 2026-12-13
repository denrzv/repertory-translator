package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotCounts;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import tools.jackson.databind.node.ObjectNode;

/** Renders the import summary as fixed-format text or as one JSON document. */
final class ImportRenderer {

    private static final String NL = System.lineSeparator();

    private ImportRenderer() {
    }

    static String json(ImportResult result) {
        SnapshotInfo info = result.snapshot();
        SnapshotCounts counts = info.counts();
        ObjectNode document = Json.object();
        document.put("status", result.status().name());
        document.put("reference", info.ref().toString());
        document.put("rows", counts.rubrics());
        document.put("chapters", counts.chapters());
        document.put("remedyLinks", counts.remedyLinks());
        document.put("references", counts.references());
        document.put("otherDatasetRecords", counts.otherDatasetRecords());
        document.set("anomalies", Json.counts(counts.anomaliesByType()));
        ObjectNode quarantined = document.putObject("quarantined");
        quarantined.put("rows", counts.quarantined().rows());
        quarantined.put("remedyLinks", counts.quarantined().remedyLinks());
        document.set("snapshot", Json.snapshot(info));
        if (result.reconciliation() != null) {
            ObjectNode memory = document.putObject("memoryReconciliation");
            memory.put("revision", result.reconciliation().revision());
            memory.put("invalidated", result.reconciliation().invalidated());
        }
        return Json.write(document);
    }

    static String text(ImportResult result) {
        SnapshotInfo info = result.snapshot();
        SnapshotCounts counts = info.counts();
        String status = result.status() == ImportResult.Status.IMPORTED ? "Imported" : "Already registered";
        return status + " snapshot " + info.ref() + NL
                + "Input: " + info.input().fileName() + " (" + info.input().size() + " bytes), "
                + info.source().structureKind() + ", source language " + info.source().sourceLanguage() + NL
                + "Rows: " + counts.rubrics() + ", chapters: " + counts.chapters() + ", remedy links: "
                + counts.remedyLinks() + ", references: " + counts.references() + ", other-dataset records: "
                + counts.otherDatasetRecords() + NL
                + "Anomalies: " + anomalies(counts.anomaliesByType()) + NL
                + "Quarantined: " + counts.quarantined().rows() + " rows, " + counts.quarantined().remedyLinks()
                + " remedy links" + NL
                + "Edition: " + info.registration().edition() + ", license evidence: "
                + info.registration().licenseEvidence() + NL
                + "Rights: " + rights(info.registration().rights()) + NL
                + (result.reconciliation() == null ? "" : "Memory evidence invalidated: "
                        + result.reconciliation().invalidated() + " (it disagrees with this snapshot), memory revision "
                        + result.reconciliation().revision() + NL);
    }

    private static String anomalies(Map<String, Long> byType) {
        if (byType.isEmpty()) {
            return "none";
        }
        StringJoiner joiner = new StringJoiner(", ");
        new TreeMap<>(byType).forEach((type, count) -> joiner.add(type + " " + count));
        return joiner.toString();
    }

    private static String rights(Rights rights) {
        StringJoiner joiner = new StringJoiner(", ");
        for (Rights.Kind kind : Rights.Kind.values()) {
            RightsDecision decision = rights.decision(kind);
            joiner.add(Json.words(kind.name()) + " " + decision + " ("
                    + (decision.permitted() ? "permitted" : "not permitted") + ")");
        }
        return joiner.toString();
    }
}
