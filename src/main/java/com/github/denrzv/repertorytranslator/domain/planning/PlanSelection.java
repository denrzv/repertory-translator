package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntFunction;

/**
 * The selection filters of a plan, normalized: every value list deduplicated and sorted in code-point order, terms
 * as their lower-cased words joined by one space. Values within one filter type unite; the working scope and the
 * filter types intersect. Selectors are resolved against the whole snapshot before any filter applies.
 */
public record PlanSelection(boolean allScopes, List<String> chapters, List<String> subtrees,
        List<String> subtreeIds, List<String> rows, List<String> ids, List<String> terms, List<String> states,
        List<String> memoryDecisions) {

    public static final String MISSING = "missing";
    public static final String SUPPLIED = "supplied";
    private static final Set<String> STATES = Set.of(MISSING, SUPPLIED);
    private static final String ALL_SCOPES_HINT = " outside the working scope; add --all-scopes to select it";

    public PlanSelection {
        chapters = normalized(chapters);
        subtrees = normalized(subtrees);
        subtreeIds = normalized(subtreeIds);
        rows = normalized(rows);
        ids = normalized(ids);
        terms = normalized(terms.stream().map(PlanSelection::termKey).toList());
        states = normalized(states);
        memoryDecisions = normalized(memoryDecisions);
        states.stream().filter(s -> !STATES.contains(s)).findFirst().ifPresent(s -> {
            throw new SelectionRejected("unknown --state " + s + "; expected missing or supplied");
        });
        memoryDecisions.forEach(PlanSelection::decision);
    }

    /** A selection without filters. */
    public static PlanSelection none(boolean allScopes) {
        return new PlanSelection(allScopes, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of());
    }

    /** The {@code --memory-decision} spelling of a decision, such as {@code no-match}. */
    public static String optionName(ReuseDecision decision) {
        return decision.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** Parses a {@code --memory-decision} value. */
    public static ReuseDecision decision(String value) {
        for (ReuseDecision decision : ReuseDecision.values()) {
            if (optionName(decision).equals(value)) {
                return decision;
            }
        }
        throw new SelectionRejected("unknown --memory-decision " + value
                + "; expected reusable, suggestion, hint, conflict, no-match or quarantined");
    }

    /** The normalized filters in a fixed order, for the report and the digest. */
    public Map<String, List<String>> definition() {
        Map<String, List<String>> definition = new LinkedHashMap<>();
        definition.put("scope", List.of(allScopes ? "ALL_SCOPES" : "DEFAULT"));
        definition.put("chapter", chapters);
        definition.put("subtree", subtrees);
        definition.put("subtreeId", subtreeIds);
        definition.put("row", rows);
        definition.put("id", ids);
        definition.put("term", terms);
        definition.put("state", states);
        definition.put("memoryDecision", memoryDecisions);
        return definition;
    }

    public boolean needsDecision() {
        return !memoryDecisions.isEmpty();
    }

    /**
     * Resolves every selector against the whole snapshot.
     *
     * @throws SelectionRejected for an unknown, ambiguous or out-of-scope selector
     */
    public Resolved resolve(List<PlanRow> snapshot) {
        return new Resolved(this, snapshot);
    }

    private static String termKey(String term) {
        List<String> words = TermMatch.words(term);
        if (words.isEmpty()) {
            throw new SelectionRejected("--term \"" + term + "\" has no word");
        }
        return String.join(" ", words);
    }

    private static List<String> normalized(List<String> values) {
        TreeSet<String> sorted = new TreeSet<>(CodePointOrder.TEXT);
        sorted.addAll(values);
        return List.copyOf(sorted);
    }

    /** The selectors resolved against one snapshot. */
    public static final class Resolved {

        private final PlanSelection selection;
        private final List<PlanRow> rows;
        private final BitSet byRow;
        private final BitSet bySubtree;
        private final BitSet byChapter;
        private final List<List<String>> termWords;
        private final Set<ReuseDecision> decisions;

        Resolved(PlanSelection selection, List<PlanRow> rows) {
            this.selection = selection;
            this.rows = rows;
            Map<String, Integer> byKey = new java.util.HashMap<>();
            for (int i = 0; i < rows.size(); i++) {
                byKey.put(rows.get(i).rowKey(), i);
            }
            NativeIdSelector nativeIds = new NativeIdSelector(rows.stream().map(PlanRow::nativeId).toList());
            this.byRow = named(selection.rows(), selection.ids(), byKey, nativeIds, "--row", "--id");
            BitSet roots = named(selection.subtrees(), selection.subtreeIds(), byKey, nativeIds, "--subtree",
                    "--subtree-id");
            this.bySubtree = roots == null ? null : expand(roots);
            this.byChapter = chapters();
            this.termWords = selection.terms().stream().map(t -> List.of(t.split(" "))).toList();
            this.decisions = selection.memoryDecisions().stream().map(PlanSelection::decision)
                    .collect(java.util.stream.Collectors.toCollection(() -> java.util.EnumSet.noneOf(
                            ReuseDecision.class)));
        }

        /** Whether row {@code i} passes every filter except the memory decision. */
        public boolean preselected(int i) {
            PlanRow row = rows.get(i);
            return inScope(row) && in(byRow, i) && in(bySubtree, i) && in(byChapter, i) && termMatches(row)
                    && stateMatches(row);
        }

        /** Whether a preselected row passes the memory-decision filter. */
        public boolean decisionMatches(ReuseDecision decision) {
            return decisions.isEmpty() || decisions.contains(decision);
        }

        /** The rows that pass every filter, given the decision of each preselected row. */
        public List<Integer> select(IntFunction<ReuseDecision> decision) {
            List<Integer> selected = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                if (preselected(i) && (decisions.isEmpty() || decisions.contains(decision.apply(i)))) {
                    selected.add(i);
                }
            }
            return selected;
        }

        private boolean inScope(PlanRow row) {
            return selection.allScopes() || !row.scope().startsWith(com.github.denrzv.repertorytranslator.domain
                    .coverage.Scope.CHAPTER_PREFIX);
        }

        private boolean termMatches(PlanRow row) {
            if (termWords.isEmpty()) {
                return true;
            }
            List<String> words = TermMatch.words(row.sourceText());
            return termWords.stream().anyMatch(t -> TermMatch.matches(words, t));
        }

        private boolean stateMatches(PlanRow row) {
            List<String> states = selection.states();
            return states.isEmpty() || states.contains(row.labeled() ? SUPPLIED : MISSING);
        }

        private static boolean in(BitSet set, int i) {
            return set == null || set.get(i);
        }

        private BitSet named(List<String> keys, List<String> ids, Map<String, Integer> byKey,
                NativeIdSelector nativeIds, String keyOption, String idOption) {
            if (keys.isEmpty() && ids.isEmpty()) {
                return null;
            }
            BitSet set = new BitSet(rows.size());
            for (String key : keys) {
                Integer index = byKey.get(key);
                if (index == null) {
                    throw new SelectionRejected("unknown " + keyOption + " " + key + ": no row of the snapshot has"
                            + " this row key");
                }
                set.set(requireInScope(index, keyOption, key));
            }
            for (String id : ids) {
                set.set(requireInScope(uniqueId(nativeIds, id, idOption), idOption, id));
            }
            return set;
        }

        private int uniqueId(NativeIdSelector nativeIds, String id, String option) {
            List<Integer> matching = nativeIds.matching(id);
            if (matching.isEmpty()) {
                throw new SelectionRejected("unknown " + option + " " + id + ": no row of the snapshot has this"
                        + " native ID");
            }
            if (matching.size() > 1) {
                throw new SelectionRejected("native ID " + id + " is ambiguous: it matches the rows "
                        + String.join(", ", matching.stream().map(i -> rows.get(i).rowKey()).toList())
                        + "; select one with --row or --subtree");
            }
            return matching.getFirst();
        }

        private int requireInScope(int index, String option, String value) {
            if (!inScope(rows.get(index))) {
                throw new SelectionRejected(option + " " + value + " is" + ALL_SCOPES_HINT);
            }
            return index;
        }

        private BitSet expand(BitSet roots) {
            List<List<Integer>> children = new ArrayList<>(rows.size());
            for (int i = 0; i < rows.size(); i++) {
                children.add(new ArrayList<>(0));
            }
            for (int i = 0; i < rows.size(); i++) {
                int parent = rows.get(i).parent();
                if (parent != PathGraph.NONE) {
                    children.get(parent).add(i);
                }
            }
            BitSet expanded = new BitSet(rows.size());
            java.util.ArrayDeque<Integer> stack = new java.util.ArrayDeque<>();
            roots.stream().forEach(stack::push);
            while (!stack.isEmpty()) {
                int row = stack.pop();
                if (!expanded.get(row)) {
                    expanded.set(row);
                    children.get(row).forEach(stack::push);
                }
            }
            return expanded;
        }

        private BitSet chapters() {
            if (selection.chapters().isEmpty()) {
                return null;
            }
            BitSet set = new BitSet(rows.size());
            for (String chapter : selection.chapters()) {
                boolean found = false;
                boolean inScope = false;
                for (int i = 0; i < rows.size(); i++) {
                    if (chapter.equals(rows.get(i).chapterId())) {
                        found = true;
                        inScope |= inScope(rows.get(i));
                        set.set(i);
                    }
                }
                rejectChapter(chapter, found, inScope);
            }
            return set;
        }

        private static void rejectChapter(String chapter, boolean found, boolean inScope) {
            if (!found) {
                throw new SelectionRejected("unknown --chapter " + chapter + ": no row of the snapshot has this"
                        + " chapter ID");
            }
            if (!inScope) {
                throw new SelectionRejected("chapter " + chapter + " is" + ALL_SCOPES_HINT);
            }
        }
    }
}
