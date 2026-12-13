package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import java.util.Map;

/**
 * The build summary: the snapshot, the memory revision it published (or the latest one when nothing was added),
 * the scope selection and the counts.
 */
public record BuildResult(SnapshotRef snapshot, long revision, boolean published, String scope, String rule,
        Counts counts) {

    /**
     * Counts of evidence added, already present, reassessed under the rule, rows skipped without a label,
     * existing entries invalidated because they disagree with the snapshot, and of the selection's evidence by
     * flag reason and upstream class.
     */
    public record Counts(long added, long present, long reassessed, long skipped, long invalidated,
            Map<EvidenceFlag, Long> flagged, Map<UpstreamClass, Long> byClass) {

        public Counts {
            flagged = Map.copyOf(flagged);
            byClass = Map.copyOf(byClass);
        }
    }
}
