package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.planning.ItemRecord;
import com.github.denrzv.repertorytranslator.application.planning.PlanRecord;
import com.github.denrzv.repertorytranslator.application.planning.PlanStore;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Clock;
import java.util.List;

/**
 * Plan writes on the locked connection (design D8). The plan is staged, its items are written in batches of at
 * most {@value PlanStore#BATCH_SIZE}, each committed, and the plan is published in one short transaction. Units and
 * effective inputs are inserted if absent and never updated or deleted.
 */
final class SqlitePlanStore extends SqlitePlanQueries implements PlanStore {

    private static final String INSERT_PLAN = "INSERT INTO translation_plan (plan_digest, status, snapshot_id,"
            + " dataset_id, snapshot_ref, rights_external_processing, rights_cross_dataset_reuse,"
            + " rights_redistribution, mode, memory_only, priority, rank_batch_size, source_language,"
            + " target_language, memory_revision, glossary_version, definition_json, profile_sha256, profile_json,"
            + " report_format, report_json, item_count, dispatchable, dispatch_block_reason, created_at)"
            + " VALUES (?, 'STAGING', (SELECT snapshot_id FROM dataset_snapshot WHERE snapshot_ref = ?"
            + " AND status = 'PUBLISHED'), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'tp-report-v1', ?, ?, ?, ?, ?)";
    private static final String INSERT_UNIT = "INSERT OR IGNORE INTO translation_unit (unit_id, source_language,"
            + " target_language, strategy, source_text, context_json, source_code_points, context_code_points)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String INSERT_INPUT = "INSERT OR IGNORE INTO effective_input (effective_input_id, unit_id,"
            + " glossary_json, hints_json, glossary_code_points, hint_code_points) VALUES (?, ?, ?, ?, ?, ?)";
    private static final String INSERT_ITEM = "INSERT INTO plan_item (plan_id, position, snapshot_id, row_key,"
            + " unit_id, effective_input_id, route, label_state, memory_decision, memory_tier, memory_result_sha256,"
            + " reuse_text, reuse_evidence_json, glossary_entries_json, hints_excluded, local_apply,"
            + " remote_translation, remote_verification, context_hash, round, credit, item_json)"
            + " VALUES (?, ?, (SELECT snapshot_id FROM translation_plan WHERE plan_id = ?), ?, ?, ?, ?, ?, ?, ?, ?,"
            + " ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final Clock clock;
    private final SqliteSnapshotStore snapshots;

    SqlitePlanStore(Connection connection, Clock clock) {
        super(connection);
        this.clock = clock;
        this.snapshots = new SqliteSnapshotStore(connection, clock);
    }

    @Override
    public int recoverAbandonedWork() {
        return snapshots.removeAbandonedStaging();
    }

    @Override
    public long stage(PlanRecord plan) {
        return write("cannot stage the plan", () -> {
            try (PreparedStatement s = connection.prepareStatement(INSERT_PLAN, Statement.RETURN_GENERATED_KEYS)) {
                int i = 1;
                s.setString(i++, plan.planDigest());
                s.setString(i++, plan.snapshotRef());
                s.setString(i++, plan.datasetId());
                s.setString(i++, plan.snapshotRef());
                s.setString(i++, plan.rights().externalProcessing().name());
                s.setString(i++, plan.rights().crossDatasetReuse().name());
                s.setString(i++, plan.rights().redistribution().name());
                s.setString(i++, plan.mode());
                s.setInt(i++, plan.memoryOnly() ? 1 : 0);
                s.setString(i++, plan.priority());
                s.setInt(i++, plan.rankBatchSize());
                s.setString(i++, plan.sourceLanguage());
                s.setString(i++, plan.targetLanguage());
                s.setLong(i++, plan.memoryRevision());
                s.setInt(i++, plan.glossaryVersion());
                s.setString(i++, plan.definitionJson());
                text(s, i++, plan.profileSha256());
                text(s, i++, plan.profileJson());
                s.setString(i++, plan.reportJson());
                s.setLong(i++, plan.itemCount());
                s.setInt(i++, plan.dispatchable() ? 1 : 0);
                text(s, i++, plan.dispatchBlockReason());
                s.setString(i, clock.instant().toString());
                s.executeUpdate();
                try (ResultSet keys = s.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    @Override
    public void writeItems(long planId, List<ItemRecord> items) {
        if (items.size() > BATCH_SIZE) {
            throw new IllegalArgumentException("a plan item batch holds at most " + BATCH_SIZE + " items");
        }
        write("cannot write plan items", () -> {
            try (PreparedStatement units = connection.prepareStatement(INSERT_UNIT);
                    PreparedStatement inputs = connection.prepareStatement(INSERT_INPUT);
                    PreparedStatement rows = connection.prepareStatement(INSERT_ITEM)) {
                for (ItemRecord item : items) {
                    unit(units, item.unit());
                    input(inputs, item.input());
                    item(rows, planId, item);
                }
                units.executeBatch();
                inputs.executeBatch();
                rows.executeBatch();
            }
            return null;
        });
    }

    @Override
    public void publish(long planId) {
        write("cannot publish the plan", () -> {
            try (PreparedStatement s = connection.prepareStatement(
                    "UPDATE translation_plan SET status = 'PUBLISHED' WHERE plan_id = ? AND status = 'STAGING'")) {
                s.setLong(1, planId);
                if (s.executeUpdate() != 1) {
                    throw new SQLException("plan " + planId + " is not staging");
                }
            }
            return null;
        });
    }

    private static void unit(PreparedStatement s, TranslationUnit unit) throws SQLException {
        s.setString(1, unit.unitId());
        s.setString(2, unit.sourceLanguage());
        s.setString(3, unit.targetLanguage());
        s.setString(4, unit.strategy().name());
        s.setString(5, unit.sourceText());
        s.setString(6, JsonCodec.strings(unit.context()));
        s.setLong(7, unit.sourceCodePoints());
        s.setLong(8, unit.contextCodePoints());
        s.addBatch();
    }

    private static void input(PreparedStatement s, EffectiveInput input) throws SQLException {
        s.setString(1, input.effectiveInputId());
        s.setString(2, input.unitId());
        s.setString(3, JsonCodec.strings(input.glossary().stream()
                .flatMap(t -> java.util.stream.Stream.of(t.entryId(), t.sourceTerm(), t.targetTerm())).toList()));
        s.setString(4, JsonCodec.strings(input.hints()));
        s.setLong(5, input.glossaryCodePoints());
        s.setLong(6, input.hintCodePoints());
        s.addBatch();
    }

    private static void item(PreparedStatement s, long planId, ItemRecord item) throws SQLException {
        int i = 1;
        s.setLong(i++, planId);
        s.setInt(i++, item.position());
        s.setLong(i++, planId);
        s.setString(i++, item.rowKey());
        s.setString(i++, item.unit().unitId());
        s.setString(i++, item.input().effectiveInputId());
        s.setString(i++, item.route());
        s.setString(i++, item.labelState());
        s.setString(i++, item.memoryDecision());
        s.setString(i++, item.memoryTier());
        s.setString(i++, item.memoryResultSha256());
        text(s, i++, item.reuseText());
        text(s, i++, item.reuseEvidenceIds() == null ? null : JsonCodec.strings(item.reuseEvidenceIds()));
        s.setString(i++, JsonCodec.strings(item.glossaryEntryIds()));
        s.setInt(i++, item.hintsExcluded());
        s.setString(i++, item.localApply());
        s.setString(i++, item.remoteTranslation());
        s.setString(i++, item.remoteVerification());
        s.setString(i++, item.contextHash());
        s.setInt(i++, item.round());
        s.setInt(i++, item.credit());
        s.setString(i, item.itemJson());
        s.addBatch();
    }

    private static void text(PreparedStatement s, int index, String value) throws SQLException {
        if (value == null) {
            s.setNull(index, Types.VARCHAR);
        } else {
            s.setString(index, value);
        }
    }

    /** One write transaction. */
    private <T> T write(String failure, Read<T> step) {
        try {
            T result = step.run();
            connection.commit();
            return result;
        } catch (SQLException e) {
            rollbackQuietly();
            throw new IllegalStateException(failure, e);
        }
    }
}
