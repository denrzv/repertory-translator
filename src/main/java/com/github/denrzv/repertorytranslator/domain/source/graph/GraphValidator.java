package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates the rows of one snapshot and derives paths and eligibility (design D8, D14). It never recurses, so
 * deep or cyclic input cannot overflow the stack, and its results do not depend on source order.
 */
public final class GraphValidator {

    /** The maximum number of rows on a path from the root to a row, both included. */
    public static final int MAX_PATH_ROWS = 256;

    static final int NO_PARENT = -1;

    /**
     * Validates the collected rows. {@code foreignNativeIds} are native IDs of other datasets in the same input,
     * used only to tell {@code PARENT_OUT_OF_SCOPE} from {@code MISSING_PARENT}.
     *
     * @throws SourceRejectedException on a cycle or a path deeper than {@link #MAX_PATH_ROWS}
     */
    public ValidationResult validate(NativeIdIndex index, Set<NativeId> foreignNativeIds, StructureKind structure) {
        List<GraphNode> nodes = new ArrayList<>(index.nodes());
        nodes.sort(Comparator.comparingLong(GraphNode::sourcePosition));
        Graph graph = new Graph(nodes);
        markDuplicates(index, graph);
        if (structure == StructureKind.EXPLICIT_PARENT) {
            resolveParents(index, foreignNativeIds, graph);
            rejectCycles(graph);
            checkLevelsAndChapters(graph);
            new PathDerivation(graph).run();
        } else {
            graph.markAllFlat();
        }
        graph.anomalies.sort(Comparator.comparingLong(Anomaly::sourcePosition)
                .thenComparing(Anomaly::type));
        return new ValidationResult(graph);
    }

    private static void markDuplicates(NativeIdIndex index, Graph graph) {
        for (NativeId id : index.duplicatedNativeIds()) {
            List<Integer> rows = index.rowsOf(id).stream().map(graph::indexOf).sorted().toList();
            for (int row : rows) {
                graph.addReason(row, QuarantineReason.DUPLICATE_NATIVE_ID);
            }
            graph.anomalies.add(new Anomaly(AnomalyType.DUPLICATE_NATIVE_ID,
                    rows.stream().map(graph::rowKey).toList(), id, graph.node(rows.getFirst()).sourcePosition(),
                    "native ID shared by " + rows.size() + " rows"));
        }
    }

    private static void resolveParents(NativeIdIndex index, Set<NativeId> foreign, Graph graph) {
        for (int i = 0; i < graph.size(); i++) {
            GraphNode node = graph.node(i);
            NativeId parentId = node.parentNativeId();
            if (parentId == null) {
                continue;
            }
            List<RowKey> candidates = index.rowsOf(parentId);
            if (candidates.size() == 1) {
                graph.parent[i] = graph.indexOf(candidates.getFirst());
            } else if (candidates.isEmpty()) {
                AnomalyType type = foreign.contains(parentId)
                        ? AnomalyType.PARENT_OUT_OF_SCOPE : AnomalyType.MISSING_PARENT;
                graph.unresolve(i, type, List.of(node.rowKey()), type == AnomalyType.MISSING_PARENT
                        ? "parent native ID matches no row"
                        : "parent native ID exists only in another dataset");
            } else {
                List<RowKey> keys = new ArrayList<>(candidates.size() + 1);
                keys.add(node.rowKey());
                keys.addAll(candidates);
                graph.unresolve(i, AnomalyType.AMBIGUOUS_PARENT, keys,
                        "parent native ID matches " + candidates.size()
                                + " rows; the first row key is the child, the others are candidates");
            }
        }
    }

    /** Iterative walk over the single resolved parent of each row; grey rows on the walk reveal a cycle. */
    private static void rejectCycles(Graph graph) {
        byte[] color = new byte[graph.size()];
        List<Integer> walk = new ArrayList<>();
        for (int start = 0; start < graph.size(); start++) {
            walk.clear();
            int current = start;
            while (current != NO_PARENT && color[current] == 0) {
                color[current] = 1;
                walk.add(current);
                current = graph.parent[current];
            }
            if (current != NO_PARENT && color[current] == 1) {
                List<Integer> cycle = walk.subList(walk.indexOf(current), walk.size());
                throw new SourceRejectedException("cycle in parent links between row keys "
                        + String.join(", ", cycle.stream().map(graph::rowKey).map(RowKey::value).toList()));
            }
            for (int row : walk) {
                color[row] = 2;
            }
        }
    }

    private static void checkLevelsAndChapters(Graph graph) {
        for (int i = 0; i < graph.size(); i++) {
            int parent = graph.parent[i];
            if (parent == NO_PARENT) {
                continue;
            }
            GraphNode child = graph.node(i);
            GraphNode parentNode = graph.node(parent);
            List<RowKey> pair = List.of(child.rowKey(), parentNode.rowKey());
            if (child.level() != null && parentNode.level() != null && child.level() != parentNode.level() + 1) {
                graph.addAnomaly(i, AnomalyType.LEVEL_MISMATCH, pair,
                        "level " + child.level() + " under parent level " + parentNode.level());
            }
            if (!child.chapter().isNull() && !parentNode.chapter().isNull()
                    && !child.chapter().equals(parentNode.chapter())) {
                graph.addAnomaly(i, AnomalyType.CHAPTER_MISMATCH, pair,
                        "chapter " + child.chapter() + " under parent chapter " + parentNode.chapter());
            }
        }
    }

    /** Breadth-first traversal of the resolved links, from rows without a resolved parent in source order. */
    private static final class PathDerivation {

        private final Graph graph;

        PathDerivation(Graph graph) {
            this.graph = graph;
        }

        void run() {
            int n = graph.size();
            int[] childStart = new int[n + 1];
            for (int i = 0; i < n; i++) {
                if (graph.parent[i] != NO_PARENT) {
                    childStart[graph.parent[i] + 1]++;
                }
            }
            for (int i = 0; i < n; i++) {
                childStart[i + 1] += childStart[i];
            }
            int[] children = new int[childStart[n]];
            int[] fill = childStart.clone();
            for (int i = 0; i < n; i++) {
                if (graph.parent[i] != NO_PARENT) {
                    children[fill[graph.parent[i]]++] = i;
                }
            }
            int[] queue = new int[n];
            int tail = 0;
            for (int i = 0; i < n; i++) {
                if (graph.parent[i] == NO_PARENT) {
                    derive(i);
                    queue[tail++] = i;
                }
            }
            for (int head = 0; head < tail; head++) {
                int row = queue[head];
                for (int c = childStart[row]; c < childStart[row + 1]; c++) {
                    derive(children[c]);
                    queue[tail++] = children[c];
                }
            }
        }

        private void derive(int row) {
            int parent = graph.parent[row];
            if (parent == NO_PARENT) {
                graph.kind[row] = graph.unresolvedReason[row] == null ? PathKind.RESOLVED : PathKind.UNRESOLVED;
                graph.depth[row] = 0;
                return;
            }
            if (graph.mask[parent] != 0) {
                graph.addReason(row, QuarantineReason.ANCESTOR_QUARANTINED);
            }
            if (graph.kind[parent] == PathKind.UNRESOLVED) {
                graph.kind[row] = PathKind.UNRESOLVED;
                graph.unresolvedReason[row] = graph.unresolvedReason[parent];
                return;
            }
            graph.kind[row] = PathKind.RESOLVED;
            graph.depth[row] = graph.depth[parent] + 1;
            if (graph.depth[row] >= MAX_PATH_ROWS) {
                throw new SourceRejectedException("DEPTH_LIMIT_EXCEEDED: the path to row key " + graph.rowKey(row)
                        + " has more than " + MAX_PATH_ROWS + " rows");
            }
        }
    }

    /** Mutable per-row state shared by the validation steps. */
    static final class Graph {

        final List<GraphNode> nodes;
        final Map<RowKey, Integer> indexByKey;
        final int[] parent;
        final int[] depth;
        final int[] mask;
        final PathKind[] kind;
        final AnomalyType[] unresolvedReason;
        final List<Anomaly> anomalies = new ArrayList<>();

        Graph(List<GraphNode> nodes) {
            this.nodes = nodes;
            int n = nodes.size();
            indexByKey = HashMap.newHashMap(n);
            for (int i = 0; i < n; i++) {
                indexByKey.put(nodes.get(i).rowKey(), i);
            }
            parent = new int[n];
            java.util.Arrays.fill(parent, NO_PARENT);
            depth = new int[n];
            mask = new int[n];
            kind = new PathKind[n];
            unresolvedReason = new AnomalyType[n];
        }

        int size() {
            return nodes.size();
        }

        GraphNode node(int row) {
            return nodes.get(row);
        }

        RowKey rowKey(int row) {
            return nodes.get(row).rowKey();
        }

        int indexOf(RowKey key) {
            return indexByKey.get(key);
        }

        void addReason(int row, QuarantineReason reason) {
            mask[row] |= 1 << reason.ordinal();
        }

        void addAnomaly(int row, AnomalyType type, List<RowKey> rowKeys, String detail) {
            addReason(row, type.reason());
            anomalies.add(new Anomaly(type, rowKeys, node(row).nativeId(), node(row).sourcePosition(), detail));
        }

        void unresolve(int row, AnomalyType type, List<RowKey> rowKeys, String detail) {
            unresolvedReason[row] = type;
            addReason(row, type.reason());
            anomalies.add(new Anomaly(type, rowKeys, node(row).parentNativeId(), node(row).sourcePosition(),
                    detail));
        }

        void markAllFlat() {
            java.util.Arrays.fill(kind, PathKind.FLAT);
        }
    }
}
