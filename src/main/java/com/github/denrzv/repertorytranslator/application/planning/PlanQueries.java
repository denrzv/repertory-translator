package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.planning.PlanRow;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Planning reads: snapshot rows, memory, the glossary and published plans. Staging plans are never visible. */
public interface PlanQueries extends MemoryQueries {

    /** Every row of a published snapshot in source order, with parent indices into the same list. */
    List<PlanRow> planRows(SnapshotRef ref);

    /** The current glossary version, or 0. */
    int glossaryVersion();

    /** Every entry approved at or before {@code version}, with retirements at or before it. */
    List<GlossaryEntry> glossaryEntries(int version);

    /** The ID of the published plan with this digest, if any. */
    Optional<Long> publishedPlan(String planDigest);

    /** Every published plan in ascending plan ID. */
    List<StoredPlan> plans();

    /** One published plan. */
    Optional<StoredPlan> plan(long planId);

    /** Streams the stored per-item JSON of a published plan in position order. */
    void forEachItemJson(long planId, Consumer<String> consumer);

    /** One published item with its row and stored applicable entries, for the glossary preview. */
    record PlannedRow(long planId, String snapshotRef, String rowKey, List<String> glossaryEntryIds) {

        public PlannedRow {
            glossaryEntryIds = List.copyOf(glossaryEntryIds);
        }
    }

    /** Streams the items of published plans with this language pair, by plan and position. */
    void forEachPlannedRow(String sourceLanguage, String targetLanguage, Consumer<PlannedRow> consumer);

    /** Runs {@code reads} in one read transaction, so they see one consistent state. */
    <T> T consistent(Supplier<T> reads);

    @Override
    void close();
}
