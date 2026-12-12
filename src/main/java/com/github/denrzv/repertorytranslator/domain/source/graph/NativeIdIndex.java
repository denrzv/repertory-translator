package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Collects the graph nodes of one snapshot while rubrics stream in, rejects duplicate row keys, and indexes
 * native IDs to row keys. Once rubrics are complete, the index resolves parent and remedy references.
 */
public final class NativeIdIndex {

    private final List<GraphNode> nodes = new ArrayList<>();
    private final Map<RowKey, Long> positions = new HashMap<>();
    private final Map<NativeId, Object> rowsByNativeId = new HashMap<>();

    /** Adds one node. A row key seen before is a hard error. */
    public void add(GraphNode node) {
        Long previous = positions.putIfAbsent(node.rowKey(), node.sourcePosition());
        if (previous != null) {
            throw new SourceRejectedException("duplicate row key " + node.rowKey() + " at source positions "
                    + previous + " and " + node.sourcePosition());
        }
        nodes.add(node);
        rowsByNativeId.merge(node.nativeId(), node.rowKey(), NativeIdIndex::append);
    }

    /** Returns the row keys with {@code nativeId}, in insertion order; empty when there is none. */
    @SuppressWarnings("unchecked")
    public List<RowKey> rowsOf(NativeId nativeId) {
        Object rows = rowsByNativeId.get(nativeId);
        if (rows == null) {
            return List.of();
        }
        return rows instanceof RowKey single ? List.of(single) : List.copyOf((List<RowKey>) rows);
    }

    /** Returns the native IDs shared by more than one row. */
    public Set<NativeId> duplicatedNativeIds() {
        Set<NativeId> duplicated = new java.util.HashSet<>();
        rowsByNativeId.forEach((id, rows) -> {
            if (rows instanceof List<?>) {
                duplicated.add(id);
            }
        });
        return duplicated;
    }

    /** Returns the collected nodes in insertion order. */
    public List<GraphNode> nodes() {
        return nodes;
    }

    public int size() {
        return nodes.size();
    }

    @SuppressWarnings("unchecked")
    private static Object append(Object existing, Object added) {
        List<RowKey> rows;
        if (existing instanceof RowKey single) {
            rows = new ArrayList<>(2);
            rows.add(single);
        } else {
            rows = (List<RowKey>) existing;
        }
        rows.add((RowKey) added);
        return rows;
    }
}
