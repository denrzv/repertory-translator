package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.importing.ContentHeader;
import com.github.denrzv.repertorytranslator.domain.source.Field;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * Computes the {@code canon-v1} content digest of a snapshot from its stored rows (design D7). The input digest,
 * rights, file name and times are not part of it, so equal logical content gives an equal digest.
 */
final class ContentDigest {

    static final String DOMAIN = "repertory-content-v1";

    private final Connection connection;
    private final long snapshotId;
    private final CanonicalEncoder encoder = CanonicalEncoder.sha256();

    private ContentDigest(Connection connection, long snapshotId) {
        this.connection = connection;
        this.snapshotId = snapshotId;
    }

    static String compute(Connection connection, long snapshotId, ContentHeader header) throws SQLException {
        return new ContentDigest(connection, snapshotId).run(header);
    }

    @FunctionalInterface
    private interface RowEncoder {
        void encode(ResultSet row) throws SQLException;
    }

    private String run(ContentHeader header) throws SQLException {
        encoder.text(DOMAIN).record("header", 6).text(header.datasetId()).text(header.adapterId())
                .integer(header.adapterVersion()).text(header.structureKind().name()).text(header.sourceLanguage())
                .text(header.schemaFingerprint());
        each("SELECT source_position, raw_json FROM source_chapter WHERE snapshot_id = ? ORDER BY source_position",
                r -> {
                    List<Field> fields = JsonCodec.parseFields(r.getString(2));
                    encoder.record("chapter", 1 + fields.size()).integer(r.getLong(1)).values(fields);
                });
        each("SELECT source_position, row_key, raw_json FROM source_rubric WHERE snapshot_id = ?"
                + " ORDER BY source_position", r -> {
                    List<Field> fields = JsonCodec.parseFields(r.getString(3));
                    encoder.record("rubric", 2 + fields.size()).integer(r.getLong(1)).text(r.getString(2))
                            .values(fields);
                });
        each("SELECT p.row_key, p.kind, p.parent_row_key, p.depth, p.ancestors_json, p.path_digest,"
                + " p.unresolved_reason, p.eligibility, p.quarantine_reasons_json FROM rubric_path p"
                + " JOIN source_rubric r ON r.snapshot_id = p.snapshot_id AND r.row_key = p.row_key"
                + " WHERE p.snapshot_id = ? ORDER BY r.source_position", r -> encoder.record("path", 9)
                        .text(r.getString(1)).text(r.getString(2)).text(r.getString(3))
                        .integer(Values.readLong(r, 4)).textList(JsonCodec.parseStrings(r.getString(5)))
                        .text(r.getString(6)).text(r.getString(7)).text(r.getString(8))
                        .textList(JsonCodec.parseStrings(r.getString(9))));
        each("SELECT source_position, raw_json, resolution, resolved_row_key, eligibility, quarantine_reasons_json"
                + " FROM source_remedy_link WHERE snapshot_id = ? ORDER BY source_position", r -> {
                    List<Field> fields = JsonCodec.parseFields(r.getString(2));
                    encoder.record("remedy_link", 5 + fields.size()).integer(r.getLong(1)).values(fields)
                            .text(r.getString(3)).text(r.getString(4)).text(r.getString(5))
                            .textList(JsonCodec.parseStrings(r.getString(6)));
                });
        each("SELECT table_name, source_position, record_json FROM source_reference_record WHERE snapshot_id = ?"
                + " ORDER BY table_name, source_position", r -> {
                    List<Field> fields = JsonCodec.parseFields(r.getString(3));
                    encoder.record("reference", 2 + fields.size()).text(r.getString(1)).integer(r.getLong(2))
                            .values(fields);
                });
        each("SELECT seq, type, row_keys_json, native_id, source_position, detail FROM import_anomaly"
                + " WHERE snapshot_id = ? ORDER BY seq", r -> encoder.record("anomaly", 6).integer(r.getLong(1))
                        .text(r.getString(2)).textList(JsonCodec.parseStrings(r.getString(3)))
                        .value(Values.read(r, 4)).integer(r.getLong(5)).text(r.getString(6)));
        return encoder.end().hexDigest();
    }

    private void each(String sql, RowEncoder rowEncoder) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, snapshotId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    rowEncoder.encode(rows);
                }
            }
        }
    }
}
