package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.execution.CandidateRepository;
import com.github.denrzv.repertorytranslator.domain.execution.ActiveSelection;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateOrigin;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateQuality;
import com.github.denrzv.repertorytranslator.domain.execution.TranslationCandidate;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Objects;

/**
 * Minimal transaction-bound candidate and selection persistence required by Group 4 (execute-translation-runs,
 * design D8/D15). Rows are append-only. An identical repeated candidate or selection is idempotent; a conflicting
 * candidate or selection for the same attempt, row or run is refused. This class never commits or rolls back.
 */
final class SqliteCandidateRepository implements CandidateRepository {

    private static final String EXISTING_CANDIDATES = "SELECT candidate_id, plan_id, plan_digest, origin,"
            + " attempt_sequence, operation, request_id, provider, contract_version, settings_fingerprint,"
            + " model_type, effective_input_id, unit_id, snapshot_id, row_key, target_text, quality, evidence_json"
            + " FROM translation_candidate WHERE run_id = ? AND position = ? AND effective_input_id = ?"
            + " AND row_key = ? AND origin = ? AND (attempt_sequence = ? OR (? IS NULL AND attempt_sequence IS NULL))"
            + " ORDER BY candidate_id";
    private static final String INSERT_CANDIDATE = "INSERT INTO translation_candidate (plan_id, plan_digest,"
            + " run_id, position, origin, attempt_sequence, operation, request_id, provider, contract_version,"
            + " settings_fingerprint, model_type, effective_input_id, unit_id, snapshot_id, row_key, target_text,"
            + " quality, evidence_json, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
            + " RETURNING candidate_id";

    private final Connection connection;

    SqliteCandidateRepository(Connection connection) {
        this.connection = connection;
    }

    @Override
    public long add(TranslationCandidate candidate) {
        Objects.requireNonNull(candidate, "candidate");
        ExistingRows existing = existingCandidates(candidate);
        if (existing.matchingId() != null) {
            return existing.matchingId();
        }
        if (existing.count() > 0) {
            throw new IllegalStateException("conflicting candidate persistence for run " + candidate.runId()
                    + " position " + candidate.workItemPosition() + " row " + candidate.rowKey());
        }
        return insert(candidate);
    }

    private record ExistingRows(long count, Long matchingId) {
    }

    private ExistingRows existingCandidates(TranslationCandidate candidate) {
        String operation = operation(candidate);
        try (PreparedStatement s = connection.prepareStatement(EXISTING_CANDIDATES)) {
            int i = 1;
            s.setLong(i++, candidate.runId());
            s.setInt(i++, candidate.workItemPosition());
            s.setString(i++, candidate.effectiveInputId());
            s.setString(i++, candidate.rowKey().value());
            s.setString(i++, candidate.origin().name());
            if (candidate.attemptSequence() == null) {
                s.setNull(i++, Types.INTEGER);
            } else {
                s.setInt(i++, candidate.attemptSequence());
            }
            if (candidate.attemptSequence() == null) {
                s.setNull(i++, Types.INTEGER);
            } else {
                s.setInt(i, candidate.attemptSequence());
            }
            try (ResultSet r = s.executeQuery()) {
                long count = 0;
                Long matching = null;
                while (r.next()) {
                    count++;
                    if (matches(r, candidate, operation)) {
                        matching = r.getLong(1);
                    }
                }
                return new ExistingRows(count, matching);
            }
        } catch (SQLException e) {
            throw failure("cannot read candidates of run " + candidate.runId(), e);
        }
    }

    private static boolean matches(ResultSet r, TranslationCandidate c, String operation) throws SQLException {
        return r.getLong(2) == c.planId() && r.getString(3).equals(c.planDigest())
                && r.getString(4).equals(c.origin().name())
                && Objects.equals(nullableInt(r, 5), c.attemptSequence())
                && Objects.equals(r.getString(6), operation)
                && Objects.equals(r.getString(7), c.requestId())
                && Objects.equals(r.getString(8), c.provider() == null ? null : c.provider().id())
                && Objects.equals(r.getString(9), c.contractVersion())
                && Objects.equals(r.getString(10), c.settingsFingerprint())
                && Objects.equals(r.getString(11), c.modelType())
                && r.getString(12).equals(c.effectiveInputId()) && r.getString(13).equals(c.unitId())
                && r.getLong(14) == c.snapshotId() && r.getString(15).equals(c.rowKey().value())
                && r.getString(16).equals(c.targetText()) && r.getString(17).equals(c.quality().name())
                && r.getString(18).equals(JsonCodec.strings(c.evidenceIds()));
    }

    private static Integer nullableInt(ResultSet r, int column) throws SQLException {
        int value = r.getInt(column);
        return r.wasNull() ? null : value;
    }

    private static String operation(TranslationCandidate candidate) {
        return candidate.origin() == CandidateOrigin.MEMORY ? null : Operation.TRANSLATE.name();
    }

    private long insert(TranslationCandidate c) {
        try (PreparedStatement s = connection.prepareStatement(INSERT_CANDIDATE)) {
            int i = 1;
            s.setLong(i++, c.planId());
            s.setString(i++, c.planDigest());
            s.setLong(i++, c.runId());
            s.setInt(i++, c.workItemPosition());
            s.setString(i++, c.origin().name());
            if (c.attemptSequence() == null) {
                s.setNull(i++, Types.INTEGER);
            } else {
                s.setInt(i++, c.attemptSequence());
            }
            nullableText(s, i++, operation(c));
            nullableText(s, i++, c.requestId());
            nullableText(s, i++, c.provider() == null ? null : c.provider().id());
            nullableText(s, i++, c.contractVersion());
            nullableText(s, i++, c.settingsFingerprint());
            nullableText(s, i++, c.modelType());
            s.setString(i++, c.effectiveInputId());
            s.setString(i++, c.unitId());
            s.setLong(i++, c.snapshotId());
            s.setString(i++, c.rowKey().value());
            s.setString(i++, c.targetText());
            s.setString(i++, c.quality().name());
            s.setString(i++, JsonCodec.strings(c.evidenceIds()));
            s.setString(i, c.createdAt().toString());
            try (ResultSet r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        } catch (SQLException e) {
            throw failure("cannot insert candidate for run " + c.runId() + " row " + c.rowKey(), e);
        }
    }

    @Override
    public long nextSelectionSequence(long snapshotId, RowKey rowKey, String targetLanguage) {
        try (PreparedStatement s = connection.prepareStatement("SELECT sequence FROM active_translation"
                + " WHERE snapshot_id = ? AND row_key = ? AND target_language = ?"
                + " ORDER BY sequence DESC LIMIT 1")) {
            s.setLong(1, snapshotId);
            s.setString(2, rowKey.value());
            s.setString(3, targetLanguage);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? r.getLong(1) + 1 : 1L;
            }
        } catch (SQLException e) {
            throw failure("cannot read the next selection sequence", e);
        }
    }

    @Override
    public void select(ActiveSelection selection) {
        Objects.requireNonNull(selection, "selection");
        if (alreadySelected(selection)) {
            return;
        }
        try (PreparedStatement s = connection.prepareStatement("INSERT INTO active_translation (snapshot_id,"
                + " row_key, target_language, sequence, candidate_id, run_id, selected_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            int i = 1;
            s.setLong(i++, selection.snapshotId());
            s.setString(i++, selection.rowKey().value());
            s.setString(i++, selection.targetLanguage());
            s.setLong(i++, selection.sequence());
            if (selection.candidateId() == null) {
                s.setNull(i++, Types.INTEGER);
            } else {
                s.setLong(i++, selection.candidateId());
            }
            s.setLong(i++, selection.runId());
            s.setString(i, selection.selectedAt().toString());
            s.executeUpdate();
        } catch (SQLException e) {
            throw failure("cannot append selection for row " + selection.rowKey(), e);
        }
    }

    private boolean alreadySelected(ActiveSelection selection) {
        try (PreparedStatement s = connection.prepareStatement("SELECT candidate_id FROM active_translation"
                + " WHERE run_id = ? AND snapshot_id = ? AND row_key = ? AND target_language = ?"
                + " ORDER BY sequence")) {
            s.setLong(1, selection.runId());
            s.setLong(2, selection.snapshotId());
            s.setString(3, selection.rowKey().value());
            s.setString(4, selection.targetLanguage());
            try (ResultSet r = s.executeQuery()) {
                boolean found = false;
                while (r.next()) {
                    found = true;
                    Long candidate = Values.readLong(r, 1);
                    if (!Objects.equals(candidate, selection.candidateId())) {
                        throw new IllegalStateException("conflicting selection persistence for row "
                                + selection.rowKey());
                    }
                }
                return found;
            }
        } catch (SQLException e) {
            throw failure("cannot read selections for row " + selection.rowKey(), e);
        }
    }

    private static void nullableText(PreparedStatement s, int index, String value) throws SQLException {
        if (value == null) {
            s.setNull(index, Types.VARCHAR);
        } else {
            s.setString(index, value);
        }
    }

    private static IllegalStateException failure(String message, Throwable cause) {
        return new IllegalStateException(message, cause);
    }
}
