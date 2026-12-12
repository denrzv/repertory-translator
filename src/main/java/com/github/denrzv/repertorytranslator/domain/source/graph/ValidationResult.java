package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The derived paths, eligibility and row anomalies of one snapshot. Paths are materialized on demand, so only
 * the per-row arrays are retained, not every ancestor list (design D8, memory).
 */
public final class ValidationResult {

    private final GraphValidator.Graph graph;

    ValidationResult(GraphValidator.Graph graph) {
        this.graph = graph;
    }

    /** Returns the number of rows. */
    public int size() {
        return graph.size();
    }

    /** Returns the row anomalies, ordered by the source position of their first row, then by type. */
    public List<Anomaly> anomalies() {
        return Collections.unmodifiableList(graph.anomalies);
    }

    /** Returns the number of quarantined rows. */
    public long quarantinedRows() {
        long count = 0;
        for (int bits : graph.mask) {
            if (bits != 0) {
                count++;
            }
        }
        return count;
    }

    /** Returns the derived path of the row at {@code index}, in ascending source position. */
    public RubricPath pathAt(int index) {
        RowKey rowKey = graph.rowKey(index);
        Quarantine quarantine = Quarantine.of(reasons(graph.mask[index]));
        int parent = graph.parent[index];
        RowKey parentKey = parent == GraphValidator.NO_PARENT ? null : graph.rowKey(parent);
        PathKind kind = graph.kind[index];
        if (kind != PathKind.RESOLVED) {
            return new RubricPath(rowKey, kind, new RubricPath.Lineage(parentKey, null, List.of()), null,
                    graph.unresolvedReason[index], quarantine);
        }
        List<Integer> chain = chain(index);
        List<RowKey> ancestors = new ArrayList<>(chain.size() - 1);
        List<PathDigest.Step> steps = new ArrayList<>(chain.size());
        for (int i = 0; i < chain.size(); i++) {
            GraphNode node = graph.node(chain.get(i));
            if (i < chain.size() - 1) {
                ancestors.add(node.rowKey());
            }
            steps.add(new PathDigest.Step(node.nativeId(), node.sourceText()));
        }
        return new RubricPath(rowKey, kind, new RubricPath.Lineage(parentKey, graph.depth[index], ancestors),
                PathDigest.of(steps), null, quarantine);
    }

    private List<Integer> chain(int index) {
        List<Integer> chain = new ArrayList<>(graph.depth[index] + 1);
        for (int row = index; row != GraphValidator.NO_PARENT; row = graph.parent[row]) {
            chain.add(row);
        }
        Collections.reverse(chain);
        return chain;
    }

    private static Set<QuarantineReason> reasons(int bits) {
        Set<QuarantineReason> reasons = EnumSet.noneOf(QuarantineReason.class);
        for (QuarantineReason reason : QuarantineReason.values()) {
            if ((bits & (1 << reason.ordinal())) != 0) {
                reasons.add(reason);
            }
        }
        return reasons;
    }
}
