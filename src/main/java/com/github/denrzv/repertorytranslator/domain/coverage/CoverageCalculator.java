package com.github.denrzv.repertorytranslator.domain.coverage;

import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Computes label and full-path coverage per scope (design D11). It does not rely on the order of its input:
 * resolved rows are evaluated by {@code (depth, source position)}, which is a topological order.
 */
public final class CoverageCalculator {

    /**
     * Calculates the report.
     *
     * @param rows every row of one snapshot, in any order
     * @param chapterNames display names by native chapter ID, for chapter scopes
     * @param hasRemedyLinks whether the snapshot has remedy links at all
     */
    public List<ScopeCoverage> calculate(List<CoverageRow> rows, Map<String, String> chapterNames,
            boolean hasRemedyLinks) {
        Map<String, Boolean> complete = completeness(rows);
        Map<String, Accumulator> byScope = new HashMap<>();
        Accumulator total = new Accumulator();
        for (CoverageRow row : rows) {
            boolean rowComplete = complete.get(row.rowKey());
            byScope.computeIfAbsent(row.scope(), key -> new Accumulator()).add(row, rowComplete);
            total.add(row, rowComplete);
        }
        List<ScopeCoverage> report = new ArrayList<>();
        for (String key : orderedKeys(byScope.keySet())) {
            report.add(byScope.get(key).toCoverage(scope(key, chapterNames), hasRemedyLinks));
        }
        if (byScope.isEmpty()) {
            report.add(total.toCoverage(new Scope(Scope.ALL, null, null), hasRemedyLinks));
        } else if (!byScope.keySet().equals(java.util.Set.of(Scope.ALL))) {
            report.add(total.toCoverage(new Scope(Scope.TOTAL, null, null), hasRemedyLinks));
        }
        return report;
    }

    private static Map<String, Boolean> completeness(List<CoverageRow> rows) {
        Map<String, Boolean> complete = HashMap.newHashMap(rows.size());
        List<CoverageRow> resolved = new ArrayList<>();
        for (CoverageRow row : rows) {
            switch (row.kind()) {
                case FLAT -> complete.put(row.rowKey(), row.facts().labeled());
                case UNRESOLVED -> complete.put(row.rowKey(), false);
                case RESOLVED -> resolved.add(row);
            }
        }
        resolved.sort(Comparator.comparingInt(CoverageRow::depth).thenComparingLong(CoverageRow::sourcePosition));
        for (CoverageRow row : resolved) {
            boolean parentComplete = row.parentRowKey() == null || complete.get(row.parentRowKey());
            complete.put(row.rowKey(), row.facts().labeled() && parentComplete);
        }
        return complete;
    }

    static List<String> orderedKeys(java.util.Set<String> keys) {
        List<String> ordered = new ArrayList<>();
        if (keys.contains(Scope.MAIN)) {
            ordered.add(Scope.MAIN);
        }
        if (keys.contains(Scope.ALL)) {
            ordered.add(Scope.ALL);
        }
        TreeSet<String> chapters = new TreeSet<>(CoverageCalculator::compareChapterKeys);
        for (String key : keys) {
            if (key.startsWith(Scope.CHAPTER_PREFIX)) {
                chapters.add(key);
            }
        }
        ordered.addAll(chapters);
        return ordered;
    }

    /** Numeric chapter IDs ascending, then non-numeric IDs in text order. */
    private static int compareChapterKeys(String left, String right) {
        Long a = numeric(left.substring(Scope.CHAPTER_PREFIX.length()));
        Long b = numeric(right.substring(Scope.CHAPTER_PREFIX.length()));
        if (a != null && b != null) {
            return a.compareTo(b);
        }
        if (a != null || b != null) {
            return a != null ? -1 : 1;
        }
        return left.compareTo(right);
    }

    private static Long numeric(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Scope scope(String key, Map<String, String> chapterNames) {
        if (key.startsWith(Scope.CHAPTER_PREFIX)) {
            String chapterId = key.substring(Scope.CHAPTER_PREFIX.length());
            return new Scope(key, chapterId, chapterNames.get(chapterId));
        }
        return new Scope(key, null, null);
    }

    private static final class Accumulator {
        private long rows;
        private long supplied;
        private long gapCodePoints;
        private long complete;
        private long unresolved;
        private long quarantined;
        private long linked;
        private long linkedComplete;

        void add(CoverageRow row, boolean rowComplete) {
            rows++;
            CoverageRow.Facts facts = row.facts();
            if (facts.labeled()) {
                supplied++;
            } else {
                gapCodePoints += facts.sourceCodePoints();
            }
            complete += rowComplete ? 1 : 0;
            unresolved += row.kind() == PathKind.UNRESOLVED ? 1 : 0;
            quarantined += facts.quarantined() ? 1 : 0;
            if (facts.hasEligibleLink()) {
                linked++;
                linkedComplete += rowComplete ? 1 : 0;
            }
        }

        ScopeCoverage toCoverage(Scope scope, boolean hasRemedyLinks) {
            return new ScopeCoverage(scope,
                    new ScopeCoverage.Labels(rows, supplied, rows - supplied, gapCodePoints),
                    new ScopeCoverage.Paths(complete, unresolved), quarantined,
                    hasRemedyLinks ? new ScopeCoverage.RemedyLinked(linked, linkedComplete) : null);
        }
    }
}
