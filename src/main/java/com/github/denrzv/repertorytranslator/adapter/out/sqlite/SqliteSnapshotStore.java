package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.importing.ContentHeader;
import com.github.denrzv.repertorytranslator.application.importing.MemoryReconciliation;
import com.github.denrzv.repertorytranslator.application.importing.Registration;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotCounts;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotStore;
import com.github.denrzv.repertorytranslator.application.importing.SourceDescription;
import com.github.denrzv.repertorytranslator.application.importing.StagingWriter;
import com.github.denrzv.repertorytranslator.application.memory.EvidenceReconciliation;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The SQLite snapshot store: staging, batched cleanup and single-transaction publication (design D3, D5), with
 * the reconciliation of stored memory evidence published in the same transaction (translation-memory D12).
 */
public final class SqliteSnapshotStore implements SnapshotStore {

    private static final List<String> STAGED_TABLES = List.of("import_anomaly", "source_remedy_link", "rubric_path",
            "source_reference_record", "source_rubric", "source_chapter");
    private static final String STAGING = "STAGING";
    /** The summary count of an {@code IMPORT} memory revision appended by a snapshot import. */
    static final String INVALIDATED_BY_SNAPSHOT_IMPORT = "invalidatedBySnapshotImport";

    private final Connection connection;
    private final Clock clock;
    private final List<SqliteStagingWriter> writers = new ArrayList<>();

    SqliteSnapshotStore(Connection connection, Clock clock) {
        this.connection = connection;
        this.clock = clock;
        try {
            connection.setAutoCommit(false);
        } catch (SQLException e) {
            throw failure("cannot configure the workspace connection", e);
        }
    }

    @Override
    public int removeAbandonedStaging() {
        List<Long> abandoned = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery(
                        "SELECT snapshot_id FROM dataset_snapshot WHERE status = 'STAGING' ORDER BY snapshot_id")) {
            while (rows.next()) {
                abandoned.add(rows.getLong(1));
            }
            connection.commit();
        } catch (SQLException e) {
            throw failure("cannot list abandoned staging snapshots", e);
        }
        abandoned.forEach(this::discard);
        try {
            SqliteRecovery.removeStagingRevisions(connection);
        } catch (SQLException e) {
            rollbackQuietly();
            throw failure("cannot remove staging memory revisions", e);
        }
        try {
            SqliteRecovery.removeStagingPlans(connection);
        } catch (SQLException e) {
            rollbackQuietly();
            throw failure("cannot remove staging plans", e);
        }
        try {
            SqliteRecovery.removeStagingRuns(connection);
        } catch (SQLException e) {
            rollbackQuietly();
            throw failure("cannot remove staging runs", e);
        }
        return abandoned.size();
    }

    @Override
    public Optional<SnapshotInfo> findPublished(SnapshotRef ref) {
        try {
            Optional<SnapshotInfo> found = SnapshotRows.byRef(connection, ref).map(SnapshotRows.Row::info);
            connection.commit();
            return found;
        } catch (SQLException e) {
            throw failure("cannot read snapshots", e);
        }
    }

    @Override
    public long createStaging(SnapshotRef ref, SnapshotInfo.Input input, Registration registration) {
        try {
            try (PreparedStatement dataset = connection.prepareStatement(
                    "INSERT OR IGNORE INTO dataset (dataset_id) VALUES (?)")) {
                dataset.setString(1, ref.dataset().value());
                dataset.executeUpdate();
            }
            long id;
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO dataset_snapshot (snapshot_ref,"
                    + " dataset_id, input_sha256, input_size, input_file_name, adapter_id, adapter_version, edition,"
                    + " license_evidence, rights_external_processing, rights_cross_dataset_reuse,"
                    + " rights_redistribution, status, imported_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                    + " 'STAGING', ?) RETURNING snapshot_id")) {
                insert.setString(1, ref.toString());
                insert.setString(2, ref.dataset().value());
                insert.setString(3, input.sha256());
                insert.setLong(4, input.size());
                insert.setString(5, input.fileName());
                insert.setString(6, ref.adapterId());
                insert.setInt(7, ref.adapterVersion());
                insert.setString(8, registration.edition());
                insert.setString(9, registration.licenseEvidence());
                insert.setString(10, registration.rights().externalProcessing().name());
                insert.setString(11, registration.rights().crossDatasetReuse().name());
                insert.setString(12, registration.rights().redistribution().name());
                insert.setString(13, clock.instant().truncatedTo(ChronoUnit.SECONDS).toString());
                try (ResultSet keys = insert.executeQuery()) {
                    keys.next();
                    id = keys.getLong(1);
                }
            }
            connection.commit();
            return id;
        } catch (SQLException e) {
            rollbackQuietly();
            throw failure("cannot create the staging snapshot", e);
        }
    }

    @Override
    public StagingWriter writer(long snapshotId) {
        SqliteStagingWriter writer = new SqliteStagingWriter(connection, snapshotId);
        writers.add(writer);
        return writer;
    }

    @Override
    public String contentDigest(long snapshotId, ContentHeader header) {
        try {
            String digest = ContentDigest.compute(connection, snapshotId, header);
            connection.commit();
            return digest;
        } catch (SQLException e) {
            throw failure("cannot compute the content digest", e);
        }
    }

    @Override
    public Optional<MemoryReconciliation> stageEvidenceReconciliation(long snapshotId, SnapshotRef ref,
            String sourceLanguage, Rights rights) {
        // The memory store shares this locked connection and is not closed: closing it would close the connection.
        SqliteMemoryStore memory = new SqliteMemoryStore(connection, clock);
        return EvidenceReconciliation.stageForSnapshot(memory, snapshotId,
                new EvidenceReconciliation.LocalSnapshot(ref, sourceLanguage, rights));
    }

    @Override
    public void discardMemoryRevision(long revision) {
        try {
            connection.rollback();
            SqliteRecovery.removeStagingRevision(connection, revision);
        } catch (SQLException e) {
            rollbackQuietly();
            throw failure("cannot remove a staging memory revision", e);
        }
    }

    @Override
    public void publish(long snapshotId, SourceDescription description, String contentDigest, SnapshotCounts counts,
            Optional<MemoryReconciliation> reconciliation) {
        try (PreparedStatement update = connection.prepareStatement("UPDATE dataset_snapshot SET status = 'PUBLISHED',"
                + " structure_kind = ?, source_language = ?, schema_fingerprint = ?, content_digest = ?,"
                + " content_digest_version = ?, rubric_count = ?, chapter_count = ?, remedy_link_count = ?,"
                + " reference_count = ?, other_dataset_record_count = ?, quarantined_row_count = ?,"
                + " quarantined_link_count = ? WHERE snapshot_id = ? AND status = 'STAGING'")) {
            update.setString(1, description.structureKind().name());
            update.setString(2, description.sourceLanguage());
            update.setString(3, description.schemaFingerprint());
            update.setString(4, contentDigest);
            update.setString(5, CanonicalEncoder.VERSION);
            update.setLong(6, counts.rubrics());
            update.setLong(7, counts.chapters());
            update.setLong(8, counts.remedyLinks());
            update.setLong(9, counts.references());
            update.setLong(10, counts.otherDatasetRecords());
            update.setLong(11, counts.quarantined().rows());
            update.setLong(12, counts.quarantined().remedyLinks());
            update.setLong(13, snapshotId);
            if (update.executeUpdate() != 1) {
                throw new IllegalStateException("the staging snapshot no longer exists");
            }
            if (reconciliation.isPresent()) {
                publishReconciliation(reconciliation.get());
            }
            connection.commit();
        } catch (SQLException e) {
            rollbackQuietly();
            throw failure("cannot publish the snapshot", e);
        }
    }

    /**
     * Deletes a staging snapshot. The status is checked before anything is deleted, and every batch delete is
     * itself restricted to a snapshot that is still {@code STAGING}, so a published snapshot is never touched.
     *
     * @throws IllegalStateException when the snapshot is published
     */
    @Override
    public void discard(long snapshotId) {
        try {
            connection.rollback();
            Optional<SnapshotStatus> snapshot = statusOf(snapshotId);
            if (snapshot.isEmpty()) {
                connection.commit();
                return;
            }
            if (!STAGING.equals(snapshot.get().status())) {
                connection.commit();
                throw new IllegalStateException("refusing to discard snapshot " + snapshotId + ": it is "
                        + snapshot.get().status() + ", not " + STAGING);
            }
            for (String table : STAGED_TABLES) {
                deleteInBatches(table, snapshotId);
            }
            update("DELETE FROM dataset_snapshot WHERE snapshot_id = ? AND status = 'STAGING'", snapshotId);
            String dataset = snapshot.get().dataset();
            try (PreparedStatement delete = connection.prepareStatement("DELETE FROM dataset WHERE dataset_id = ?"
                    + " AND NOT EXISTS (SELECT 1 FROM dataset_snapshot WHERE dataset_id = ?)")) {
                delete.setString(1, dataset);
                delete.setString(2, dataset);
                delete.executeUpdate();
            }
            connection.commit();
        } catch (SQLException e) {
            rollbackQuietly();
            throw failure("cannot remove a staging snapshot", e);
        }
    }

    /** Publishes the staged reconciliation revision inside the snapshot's publishing transaction. */
    private void publishReconciliation(MemoryReconciliation reconciliation) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement("UPDATE memory_revision SET status = 'PUBLISHED',"
                + " summary_json = ? WHERE revision_id = ? AND status = 'STAGING'")) {
            update.setString(1, JsonCodec.counts(Map.of(INVALIDATED_BY_SNAPSHOT_IMPORT,
                    reconciliation.invalidated())));
            update.setLong(2, reconciliation.revision());
            if (update.executeUpdate() != 1) {
                throw new IllegalStateException("the staging memory revision " + reconciliation.revision()
                        + " no longer exists");
            }
        }
    }

    /** Returns the dataset ID and status of a snapshot, if it exists. */
    private Optional<SnapshotStatus> statusOf(long snapshotId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT dataset_id, status FROM dataset_snapshot WHERE snapshot_id = ?")) {
            select.setLong(1, snapshotId);
            try (ResultSet rows = select.executeQuery()) {
                return rows.next() ? Optional.of(new SnapshotStatus(rows.getString(1), rows.getString(2)))
                        : Optional.empty();
            }
        }
    }

    @Override
    public void close() {
        writers.forEach(SqliteStagingWriter::close);
        rollbackQuietly();
        SqliteWorkspace.closeQuietly(connection);
    }

    private void deleteInBatches(String table, long snapshotId) throws SQLException {
        String sql = "DELETE FROM " + table + " WHERE rowid IN (SELECT rowid FROM " + table
                + " WHERE snapshot_id = ?1 AND EXISTS (SELECT 1 FROM dataset_snapshot WHERE snapshot_id = ?1"
                + " AND status = 'STAGING') LIMIT " + SqliteStagingWriter.BATCH_SIZE + ")";
        while (update(sql, snapshotId) > 0) {
            connection.commit();
        }
    }

    private int update(String sql, long snapshotId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, snapshotId);
            return statement.executeUpdate();
        }
    }

    private void rollbackQuietly() {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // The original failure is reported instead.
        }
    }

    private record SnapshotStatus(String dataset, String status) {
    }

    private static IllegalStateException failure(String message, SQLException cause) {
        return new IllegalStateException(message, cause);
    }
}
