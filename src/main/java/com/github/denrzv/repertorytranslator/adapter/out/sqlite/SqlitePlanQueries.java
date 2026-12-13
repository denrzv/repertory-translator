package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.planning.PlanQueries;
import com.github.denrzv.repertorytranslator.application.planning.StoredPlan;
import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.planning.CodePointOrder;
import com.github.denrzv.repertorytranslator.domain.planning.PathGraph;
import com.github.denrzv.repertorytranslator.domain.planning.PlanRow;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.Eligibility;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Planning reads (design D8) on a read-only connection or the locked writing connection. Only {@code PUBLISHED}
 * plans are visible. Items are read in keyset pages of {@value #PAGE}.
 */
class SqlitePlanQueries extends SqliteMemoryQueries implements PlanQueries {

    static final int PAGE = 5_000;
    private static final String PLAN_COLUMNS = "plan_id, plan_digest, dataset_id, snapshot_ref, mode, memory_only,"
            + " source_language, target_language, memory_revision, glossary_version, item_count, report_format,"
            + " report_json, created_at FROM translation_plan WHERE status = 'PUBLISHED'";
    private static final String PLAN_ROWS = "SELECT r.row_key, r.native_id, r.chapter_native_id, r.scope, p.kind,"
            + " p.parent_row_key, p.depth, r.supplied_ru, p.eligibility, p.quarantine_reasons_json, r.source_text,"
            + " EXISTS (SELECT 1 FROM source_remedy_link l WHERE l.snapshot_id = r.snapshot_id"
            + " AND l.resolved_row_key = r.row_key AND l.eligibility = 'ELIGIBLE')"
            + " FROM source_rubric r JOIN rubric_path p ON p.snapshot_id = r.snapshot_id AND p.row_key = r.row_key"
            + " WHERE r.snapshot_id = ? ORDER BY r.source_position";

    SqlitePlanQueries(Connection connection) {
        super(connection);
    }

    @Override
    public List<PlanRow> planRows(SnapshotRef ref) {
        return read(() -> {
            long snapshotId = SnapshotRows.byRef(connection, ref)
                    .orElseThrow(() -> new IllegalStateException("snapshot " + ref + " is not published")).snapshotId();
            List<RawRow> raw = new ArrayList<>();
            Map<String, Integer> index = new HashMap<>();
            try (PreparedStatement s = connection.prepareStatement(PLAN_ROWS)) {
                s.setLong(1, snapshotId);
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) {
                        RawRow row = rawRow(r);
                        index.put(row.rowKey(), raw.size());
                        raw.add(row);
                    }
                }
            }
            List<PlanRow> rows = new ArrayList<>(raw.size());
            for (RawRow row : raw) {
                rows.add(row.resolve(index));
            }
            return rows;
        });
    }

    /** One row as read, with its parent row key not yet resolved to an index. */
    private record RawRow(String rowKey, TypedValue nativeId, String chapterId, String scope, PathKind kind,
            String parentKey, int depth, boolean labeled, List<String> reasons, boolean linked, String text) {

        PlanRow resolve(Map<String, Integer> index) {
            int parent = kind == PathKind.RESOLVED && parentKey != null ? index.get(parentKey) : PathGraph.NONE;
            return new PlanRow(rowKey, nativeId, chapterId, scope, kind, parent, depth, labeled, reasons, linked,
                    text);
        }
    }

    private static RawRow rawRow(ResultSet r) throws SQLException {
        int depth = r.getInt(7);
        TypedValue chapter = Values.read(r, 3);
        List<String> reasons = Eligibility.valueOf(r.getString(9)) == Eligibility.QUARANTINED
                ? JsonCodec.parseStrings(r.getString(10)) : List.of();
        return new RawRow(r.getString(1), Values.read(r, 2),
                chapter instanceof TypedValue.Null ? null : CodePointOrder.render(chapter), r.getString(4),
                PathKind.valueOf(r.getString(5)), r.getString(6), depth, !Text.isBlank(r.getString(8)), reasons,
                r.getBoolean(12), r.getString(11));
    }

    @Override
    public int glossaryVersion() {
        return read(() -> SqliteGlossaryStore.currentVersion(connection));
    }

    @Override
    public List<GlossaryEntry> glossaryEntries(int version) {
        return read(() -> SqliteGlossaryStore.entries(connection, version));
    }

    @Override
    public Optional<Long> publishedPlan(String planDigest) {
        return read(() -> {
            try (PreparedStatement s = connection.prepareStatement(
                    "SELECT plan_id FROM translation_plan WHERE plan_digest = ? AND status = 'PUBLISHED'")) {
                s.setString(1, planDigest);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? Optional.of(r.getLong(1)) : Optional.<Long>empty();
                }
            }
        });
    }

    @Override
    public List<StoredPlan> plans() {
        return read(() -> {
            List<StoredPlan> plans = new ArrayList<>();
            try (PreparedStatement s = connection.prepareStatement("SELECT " + PLAN_COLUMNS + " ORDER BY plan_id");
                    ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    plans.add(plan(r));
                }
            }
            return plans;
        });
    }

    @Override
    public Optional<StoredPlan> plan(long planId) {
        return read(() -> {
            try (PreparedStatement s = connection.prepareStatement("SELECT " + PLAN_COLUMNS + " AND plan_id = ?")) {
                s.setLong(1, planId);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? Optional.of(plan(r)) : Optional.<StoredPlan>empty();
                }
            }
        });
    }

    private static StoredPlan plan(ResultSet r) throws SQLException {
        return new StoredPlan(r.getLong(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5),
                r.getInt(6) == 1, r.getString(7), r.getString(8), r.getLong(9), r.getInt(10), r.getLong(11),
                r.getString(12), r.getString(13), r.getString(14));
    }

    @Override
    public void forEachItemJson(long planId, Consumer<String> consumer) {
        int after = 0;
        while (true) {
            int from = after;
            List<String> page = new ArrayList<>();
            int last = read(() -> {
                int position = from;
                try (PreparedStatement s = connection.prepareStatement("SELECT i.position, i.item_json"
                        + " FROM plan_item i JOIN translation_plan p ON p.plan_id = i.plan_id AND p.status = 'PUBLISHED'"
                        + " WHERE i.plan_id = ? AND i.position > ? ORDER BY i.position LIMIT " + PAGE)) {
                    s.setLong(1, planId);
                    s.setInt(2, from);
                    try (ResultSet r = s.executeQuery()) {
                        while (r.next()) {
                            position = r.getInt(1);
                            page.add(r.getString(2));
                        }
                    }
                }
                return position;
            });
            if (page.isEmpty()) {
                return;
            }
            page.forEach(consumer);
            after = last;
        }
    }

    @Override
    public void forEachPlannedRow(String sourceLanguage, String targetLanguage, Consumer<PlannedRow> consumer) {
        List<PlannedRow> rows = read(() -> {
            List<PlannedRow> loaded = new ArrayList<>();
            try (PreparedStatement s = connection.prepareStatement("SELECT p.plan_id, p.snapshot_ref, i.row_key,"
                    + " i.glossary_entries_json FROM translation_plan p JOIN plan_item i ON i.plan_id = p.plan_id"
                    + " WHERE p.status = 'PUBLISHED' AND p.source_language = ? AND p.target_language = ?"
                    + " ORDER BY p.plan_id, i.position")) {
                s.setString(1, sourceLanguage);
                s.setString(2, targetLanguage);
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) {
                        loaded.add(new PlannedRow(r.getLong(1), r.getString(2), r.getString(3),
                                JsonCodec.parseStrings(r.getString(4))));
                    }
                }
            }
            return loaded;
        });
        rows.forEach(consumer);
    }

    @Override
    public <T> T consistent(Supplier<T> reads) {
        return consistently(reads);
    }
}
