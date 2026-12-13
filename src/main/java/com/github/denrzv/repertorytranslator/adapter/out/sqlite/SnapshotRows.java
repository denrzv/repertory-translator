package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.importing.Registration;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotCounts;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Reads published snapshot rows from {@code dataset_snapshot}. Only {@code PUBLISHED} rows are ever returned. */
final class SnapshotRows {

    static final String PUBLISHED = "PUBLISHED";

    private static final String SELECT = "SELECT snapshot_id, snapshot_ref, input_sha256, input_size,"
            + " input_file_name, structure_kind, source_language, schema_fingerprint, content_digest,"
            + " content_digest_version, edition, license_evidence, rights_external_processing,"
            + " rights_cross_dataset_reuse, rights_redistribution, rubric_count, chapter_count, remedy_link_count,"
            + " reference_count, other_dataset_record_count, quarantined_row_count, quarantined_link_count,"
            + " imported_at FROM dataset_snapshot WHERE status = '" + PUBLISHED + "' AND ";

    /** A published snapshot with its internal ID. */
    record Row(long snapshotId, SnapshotInfo info) {
    }

    private SnapshotRows() {
    }

    static Optional<Row> byRef(Connection connection, SnapshotRef ref) throws SQLException {
        List<Row> rows = query(connection, "snapshot_ref = ?", ref.toString());
        return rows.stream().findFirst();
    }

    static List<Row> byDataset(Connection connection, String datasetId) throws SQLException {
        return query(connection, "dataset_id = ? ORDER BY snapshot_ref", datasetId);
    }

    /** Every published snapshot, ordered by reference. */
    static List<Row> all(Connection connection) throws SQLException {
        return query(connection, "1 = 1 ORDER BY snapshot_ref", null);
    }

    private static List<Row> query(Connection connection, String condition, String argument) throws SQLException {
        List<Row> rows = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(SELECT + condition)) {
            if (argument != null) {
                statement.setString(1, argument);
            }
            try (ResultSet r = statement.executeQuery()) {
                while (r.next()) {
                    long id = r.getLong(1);
                    rows.add(new Row(id, map(r, anomalyCounts(connection, id))));
                }
            }
        }
        return rows;
    }

    private static SnapshotInfo map(ResultSet r, Map<String, Long> anomalies) throws SQLException {
        SnapshotInfo.Input input = new SnapshotInfo.Input(r.getString(3), r.getLong(4), r.getString(5));
        SnapshotInfo.Source source = new SnapshotInfo.Source(StructureKind.valueOf(r.getString(6)), r.getString(7),
                r.getString(8), r.getString(9), r.getString(10));
        Rights rights = new Rights(RightsDecision.valueOf(r.getString(13)), RightsDecision.valueOf(r.getString(14)),
                RightsDecision.valueOf(r.getString(15)));
        Registration registration = new Registration(r.getString(11), r.getString(12), rights);
        SnapshotCounts counts = new SnapshotCounts(r.getLong(16), r.getLong(17), r.getLong(18), r.getLong(19),
                r.getLong(20), new SnapshotCounts.Quarantined(r.getLong(21), r.getLong(22)), anomalies);
        return new SnapshotInfo(SnapshotRef.parse(r.getString(2)), input, source, registration, counts,
                r.getString(23));
    }

    private static Map<String, Long> anomalyCounts(Connection connection, long snapshotId) throws SQLException {
        Map<String, Long> counts = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT type, count(*) FROM import_anomaly WHERE snapshot_id = ? GROUP BY type")) {
            statement.setLong(1, snapshotId);
            try (ResultSet r = statement.executeQuery()) {
                while (r.next()) {
                    counts.put(r.getString(1), r.getLong(2));
                }
            }
        }
        return counts;
    }
}
