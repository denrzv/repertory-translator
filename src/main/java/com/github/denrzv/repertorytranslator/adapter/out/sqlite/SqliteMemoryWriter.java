package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.memory.MemoryWriter;
import com.github.denrzv.repertorytranslator.application.memory.StoredEvidence;
import com.github.denrzv.repertorytranslator.domain.memory.ContextKeys;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceId;
import com.github.denrzv.repertorytranslator.domain.memory.InvalidationReason;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

/**
 * Batched inserts of one staging revision. A flush executes evidence, then keys, then assessments, then
 * decisions, then invalidations, so foreign keys hold, and commits; per-evidence {@code seq} values are assigned in insertion order.
 */
final class SqliteMemoryWriter implements MemoryWriter {

    /** The stored quality state of evidence built from supplied labels. */
    static final String QUALITY = "IMPORTED_UNVERIFIED";

    private static final String EVIDENCE = "INSERT INTO memory_evidence (evidence_id, revision_id, origin, quality,"
            + " dataset_id, snapshot_ref, row_key, native_id, source_scope, source_language, target_language,"
            + " path_kind, source_text, context_json, target_text, upstream_tag, reuse_scope,"
            + " rights_external_processing, rights_cross_dataset_reuse, rights_redistribution, identity_version,"
            + " bundle_sha256) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String KEY = "INSERT INTO memory_evidence_key (evidence_id, key_kind, key_hash)"
            + " VALUES (?, ?, ?)";
    private static final String ASSESSMENT = "INSERT INTO memory_evidence_assessment (evidence_id, evidence_rule,"
            + " seq, revision_id, auto_flags_json) SELECT ?1, ?2, COALESCE(MAX(seq), 0) + 1, ?3, ?4"
            + " FROM memory_evidence_assessment WHERE evidence_id = ?1";
    private static final String DECISION = "INSERT INTO memory_evidence_decision (evidence_id, seq, kind, reason,"
            + " decided_at, revision_id, source) SELECT ?1, COALESCE(MAX(seq), 0) + 1, ?2, ?3, ?4, ?5, ?6"
            + " FROM memory_evidence_decision WHERE evidence_id = ?1";
    private static final String INVALIDATION = "INSERT INTO memory_evidence_invalidation (evidence_id, revision_id,"
            + " snapshot_ref, reason) VALUES (?, ?, ?, ?)";

    private final Connection connection;
    private final long revision;
    private final List<PreparedStatement> statements;
    private final PreparedStatement evidence;
    private final PreparedStatement keys;
    private final PreparedStatement assessments;
    private final PreparedStatement decisions;
    private final PreparedStatement invalidations;
    private int pending;

    SqliteMemoryWriter(Connection connection, long revision) {
        this.connection = connection;
        this.revision = revision;
        try {
            this.evidence = connection.prepareStatement(EVIDENCE);
            this.keys = connection.prepareStatement(KEY);
            this.assessments = connection.prepareStatement(ASSESSMENT);
            this.decisions = connection.prepareStatement(DECISION);
            this.invalidations = connection.prepareStatement(INVALIDATION);
        } catch (SQLException e) {
            throw new IllegalStateException("cannot prepare memory writes", e);
        }
        this.statements = List.of(evidence, keys, assessments, decisions, invalidations);
    }

    @Override
    public void evidence(Evidence e, ContextKeys contextKeys, String bundleSha256) {
        try {
            int i = 0;
            evidence.setString(++i, e.evidenceId());
            evidence.setLong(++i, revision);
            evidence.setString(++i, e.origin().name());
            evidence.setString(++i, QUALITY);
            evidence.setString(++i, e.location().dataset().value());
            evidence.setString(++i, e.location().snapshotRef());
            evidence.setString(++i, e.location().rowKey());
            Values.bind(evidence, ++i, e.location().nativeId());
            evidence.setString(++i, e.location().sourceScope());
            evidence.setString(++i, e.content().sourceLanguage());
            evidence.setString(++i, e.content().targetLanguage());
            evidence.setString(++i, e.content().pathKind().name());
            evidence.setString(++i, e.content().sourceText());
            evidence.setString(++i, JsonCodec.strings(e.content().context()));
            evidence.setString(++i, e.content().targetText());
            evidence.setString(++i, e.upstreamTag());
            evidence.setString(++i, e.reuseScope().toString());
            evidence.setString(++i, e.rights().externalProcessing().name());
            evidence.setString(++i, e.rights().crossDatasetReuse().name());
            evidence.setString(++i, e.rights().redistribution().name());
            evidence.setString(++i, EvidenceId.VERSION);
            evidence.setString(++i, bundleSha256);
            evidence.addBatch();
            for (var key : contextKeys.keys().entrySet()) {
                keys.setString(1, e.evidenceId());
                keys.setString(2, key.getKey().name());
                keys.setString(3, key.getValue());
                keys.addBatch();
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("cannot stage evidence", ex);
        }
        count();
    }

    @Override
    public void assessment(String evidenceId, StoredEvidence.Assessment assessment) {
        try {
            assessments.setString(1, evidenceId);
            assessments.setString(2, assessment.rule());
            assessments.setLong(3, revision);
            assessments.setString(4, flags(assessment));
            assessments.addBatch();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot stage an assessment", e);
        }
        count();
    }

    @Override
    public void decision(String evidenceId, StoredEvidence.Decision decision) {
        try {
            decisions.setString(1, evidenceId);
            decisions.setString(2, decision.kind().name());
            decisions.setString(3, decision.reason());
            decisions.setString(4, decision.decidedAt());
            decisions.setLong(5, revision);
            decisions.setString(6, decision.source());
            decisions.addBatch();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot stage a decision", e);
        }
        count();
    }

    @Override
    public void invalidation(String evidenceId, String snapshotRef, InvalidationReason reason) {
        try {
            invalidations.setString(1, evidenceId);
            invalidations.setLong(2, revision);
            invalidations.setString(3, snapshotRef);
            invalidations.setString(4, reason.name());
            invalidations.addBatch();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot stage an invalidation", e);
        }
        count();
    }

    @Override
    public void flush() {
        try {
            for (PreparedStatement statement : statements) {
                statement.executeBatch();
            }
            connection.commit();
            pending = 0;
        } catch (SQLException e) {
            try {
                connection.rollback();
            } catch (SQLException ignored) {
                // The original failure is reported instead.
            }
            throw new IllegalStateException("cannot write a memory batch", e);
        }
    }

    void close() {
        statements.forEach(SqliteWorkspace::closeQuietly);
    }

    /** The sorted reason names of an assessment as a JSON array. */
    static String flags(StoredEvidence.Assessment assessment) {
        return JsonCodec.strings(assessment.flags().stream().sorted().map(EvidenceFlag::name).toList());
    }

    private void count() {
        if (++pending >= BATCH_SIZE) {
            flush();
        }
    }
}
