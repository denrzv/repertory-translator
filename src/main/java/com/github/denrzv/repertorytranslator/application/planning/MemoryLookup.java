package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.application.memory.MemoryMatcher;
import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.application.memory.SourceRow;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.planning.PlanRow;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Memory decisions at the pinned revision through {@link MemoryMatcher}, so plan routes equal
 * {@code memory lookup --revision R} decisions by construction. Rows are matched in chunks of {@value #CHUNK}.
 */
final class MemoryLookup {

    static final int CHUNK = 500;

    private final MemoryMatcher matcher;
    private final PlanInputs inputs;
    private final SnapshotModel model;
    private final Map<Integer, MatchResult> results = new HashMap<>();

    MemoryLookup(MemoryQueries queries, PlanInputs inputs, SnapshotModel model) {
        this.matcher = new MemoryMatcher(queries, inputs.memoryRevision());
        this.inputs = inputs;
        this.model = model;
    }

    /** Matches every given row not matched yet. */
    void match(List<Integer> indices) {
        List<Integer> pending = indices.stream().filter(i -> !results.containsKey(i)).toList();
        for (int start = 0; start < pending.size(); start += CHUNK) {
            List<Integer> chunk = pending.subList(start, Math.min(pending.size(), start + CHUNK));
            List<MemoryMatcher.Target> targets = new ArrayList<>(chunk.size());
            for (int i : chunk) {
                targets.add(new MemoryMatcher.Target(inputs.snapshotRef(), inputs.snapshot().ref().dataset(),
                        inputs.sourceLanguage(), sourceRow(i)));
            }
            List<MatchResult> matched = matcher.match(targets);
            for (int k = 0; k < chunk.size(); k++) {
                results.put(chunk.get(k), matched.get(k));
            }
        }
    }

    MatchResult result(int i) {
        return results.get(i);
    }

    int policyVersion(String dataset) {
        return matcher.policyVersion(new com.github.denrzv.repertorytranslator.domain.source.DatasetId(dataset));
    }

    /** Whether an evidence entry may be transmitted under the estimation hypothesis (design D5). */
    boolean transmittableAssumingTarget(String evidenceId) {
        MemoryMatcher.EvidenceSource source = matcher.source(evidenceId);
        return source != null && (source.snapshotRef().equals(inputs.snapshotRef())
                || source.externalProcessing() == RightsDecision.PERMITTED);
    }

    /** Whether an evidence entry's recorded external-processing right is {@code PERMITTED}. */
    boolean transmittable(String evidenceId) {
        MemoryMatcher.EvidenceSource source = matcher.source(evidenceId);
        return source != null && source.externalProcessing() == RightsDecision.PERMITTED;
    }

    private SourceRow sourceRow(int i) {
        PlanRow row = model.row(i);
        return new SourceRow(row.rowKey(), row.nativeId(), row.scope(), row.kind(), model.ancestors(i),
                row.quarantineReasons(), row.sourceText(), null, null);
    }
}
