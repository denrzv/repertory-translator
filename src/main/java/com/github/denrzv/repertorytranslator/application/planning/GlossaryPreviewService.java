package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.application.glossary.GlossaryService;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryStore;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.memory.WorkingScope;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.planning.GlossaryApplicability;
import com.github.denrzv.repertorytranslator.domain.planning.PlanRow;
import com.github.denrzv.repertorytranslator.domain.planning.TermMatch;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * {@code glossary approve|retire --preview} (design D10). It reads the snapshots, the latest glossary version
 * {@code L} and the stored plans in one read transaction, runs the same validation as the change, and evaluates
 * only the change from {@code L} to {@code L+1}. It takes no lock and writes nothing, so it never authorizes the
 * change: the change validates again under the lock.
 */
public final class GlossaryPreviewService {

    public static final String APPROVE = "APPROVE";
    public static final String RETIRE = "RETIRE";
    public static final String SUPPLIED_LABELS_UNCHANGED = "SUPPLIED_LABELS_ARE_NOT_CHANGED_BY_A_GLOSSARY_ENTRY";
    public static final String PLANS_NEVER_CHANGE = "STORED_PLANS_NEVER_CHANGE_A_CHANGE_REACHES_A_PLAN_ONLY_THROUGH_A_NEW_PLAN";
    public static final String NOT_AUTHORIZED = "PREVIEW_DOES_NOT_AUTHORIZE_THE_CHANGE_IT_VALIDATES_AGAIN_UNDER_THE_LOCK";
    public static final String LATER_CHANGE = "A_CHANGE_COMMITTED_AFTER_THE_PREVIEW_MAY_GIVE_ANOTHER_VERSION_OR_A_REFUSAL";
    public static final String TARGET_NOT_PLANNED = "TARGET_LANGUAGE_NOT_PLANNED";

    private final PlanStorage storage;

    public GlossaryPreviewService(PlanStorage storage) {
        this.storage = storage;
    }

    /** One affected row of a snapshot. */
    public record AffectedRow(String snapshotRef, String rowKey, TypedValue nativeId, String labelState) {
    }

    /** Affected row counts of one snapshot by label state. */
    public record SnapshotCounts(String snapshotRef, String dataset, long gaps, long supplied) {
    }

    /** A stored plan with at least one affected item. */
    public record AffectedPlan(long planId, int pinnedGlossaryVersion, int versionsBehind, long affectedItems) {
    }

    /** The preview of one approval or retirement. */
    public record Preview(String change, String entryId, String sourceLanguage, String targetLanguage,
            int readVersion, int wouldCreateVersion, boolean allScopes, List<SnapshotCounts> snapshots,
            List<AffectedRow> rows, List<AffectedPlan> plans, List<String> notices) {

        public Preview {
            snapshots = List.copyOf(snapshots);
            rows = List.copyOf(rows);
            plans = List.copyOf(plans);
            notices = List.copyOf(notices);
        }
    }

    public Preview approve(GlossaryService.ApproveRequest request, boolean allScopes) {
        GlossaryStore.NewEntry entry = GlossaryService.newEntry(request);
        try (PlanQueries queries = storage.openPlanForRead(request.workspace())) {
            return queries.consistent(() -> {
                int version = queries.glossaryVersion();
                GlossaryService.checkApproval(queries.glossaryEntries(version), version, entry);
                GlossaryEntry hypothetical = new GlossaryEntry("g" + (version + 1), entry.sourceLanguage(),
                        entry.targetLanguage(), entry.sourceTerm(), entry.targetTerm(), entry.dataset(),
                        entry.chapterContext(), entry.note(), version + 1, null, null);
                return evaluate(queries, APPROVE, hypothetical, version, allScopes);
            });
        }
    }

    public Preview retire(String entryId, String reason, boolean allScopes, Path workspace) {
        GlossaryService.checkRetireRequest(entryId, reason);
        try (PlanQueries queries = storage.openPlanForRead(workspace)) {
            return queries.consistent(() -> {
                int version = queries.glossaryVersion();
                GlossaryEntry entry = GlossaryService.checkRetirement(queries.glossaryEntries(version), version,
                        entryId);
                return evaluate(queries, RETIRE, entry, version, allScopes);
            });
        }
    }

    private static Preview evaluate(PlanQueries queries, String change, GlossaryEntry entry, int version,
            boolean allScopes) {
        List<SnapshotCounts> counts = new ArrayList<>();
        List<AffectedRow> rows = new ArrayList<>();
        Map<String, Set<String>> applying = new HashMap<>();
        for (SnapshotInfo snapshot : queries.allPublishedSnapshots()) {
            if (!snapshot.source().sourceLanguage().equals(entry.sourceLanguage())) {
                continue;
            }
            String ref = snapshot.ref().toString();
            int from = rows.size();
            applying.put(ref, applyingRows(queries, snapshot, entry, allScopes, rows));
            List<AffectedRow> own = rows.subList(from, rows.size());
            long gaps = own.stream().filter(r -> r.labelState().equals(PlanReport.MISSING)).count();
            long supplied = own.size() - gaps;
            if (!own.isEmpty()) {
                counts.add(new SnapshotCounts(ref, snapshot.ref().dataset().value(), gaps, supplied));
            }
        }
        List<AffectedPlan> plans = plans(queries, change, entry, version, applying);
        List<String> notices = new ArrayList<>(List.of(SUPPLIED_LABELS_UNCHANGED, PLANS_NEVER_CHANGE, NOT_AUTHORIZED,
                LATER_CHANGE));
        if (!PlanInputs.TARGET_LANGUAGE.equals(entry.targetLanguage())) {
            notices.add(TARGET_NOT_PLANNED);
        }
        return new Preview(change, entry.entryId(), entry.sourceLanguage(), entry.targetLanguage(), version,
                version + 1, allScopes, counts, rows, plans, notices);
    }

    /**
     * The keys of every row of {@code snapshot} the entry applies to, in any scope (plan items may come from an
     * all-scopes plan); the rows in the reporting scope are added to {@code affected}.
     */
    private static Set<String> applyingRows(PlanQueries queries, SnapshotInfo snapshot, GlossaryEntry entry,
            boolean allScopes, List<AffectedRow> affected) {
        GlossaryApplicability applicability = new GlossaryApplicability(List.of(entry),
                snapshot.source().sourceLanguage(), PlanInputs.TARGET_LANGUAGE, snapshot.ref().dataset().value());
        SnapshotModel model = new SnapshotModel(queries.planRows(snapshot.ref()));
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < model.size(); i++) {
            PlanRow row = model.row(i);
            List<String> ancestors = model.ancestors(i);
            String root = ancestors.isEmpty() ? row.sourceText() : ancestors.getFirst();
            if (applicability.applicable(TermMatch.words(row.sourceText()), row.kind(), root).isEmpty()) {
                continue;
            }
            keys.add(row.rowKey());
            if (WorkingScope.includes(row.scope(), allScopes)) {
                affected.add(new AffectedRow(snapshot.ref().toString(), row.rowKey(), row.nativeId(),
                        PlanReport.labelState(row)));
            }
        }
        return keys;
    }

    private static List<AffectedPlan> plans(PlanQueries queries, String change, GlossaryEntry entry, int version,
            Map<String, Set<String>> applying) {
        Map<Long, Long> affected = new TreeMap<>();
        queries.forEachPlannedRow(entry.sourceLanguage(), entry.targetLanguage(), item -> {
            boolean hit = APPROVE.equals(change)
                    ? applying.getOrDefault(item.snapshotRef(), Set.of()).contains(item.rowKey())
                    : item.glossaryEntryIds().contains(entry.entryId());
            if (hit) {
                affected.merge(item.planId(), 1L, Long::sum);
            }
        });
        Map<Long, StoredPlan> stored = new HashMap<>();
        queries.plans().forEach(p -> stored.put(p.planId(), p));
        List<AffectedPlan> plans = new ArrayList<>();
        affected.forEach((id, items) -> {
            int pinned = stored.get(id).glossaryVersion();
            plans.add(new AffectedPlan(id, pinned, version - pinned, items));
        });
        return plans;
    }
}
