package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.coverage.SnapshotQueries;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.coverage.CoverageRow;
import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.graph.Eligibility;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Read-only queries over published snapshots on a {@code mode=ro} connection. */
public final class SqliteSnapshotQueries implements SnapshotQueries {

    private static final String COVERAGE_ROWS = "SELECT r.row_key, r.source_position, r.scope, p.kind,"
            + " p.parent_row_key, p.depth, p.eligibility, r.supplied_ru, r.source_text,"
            + " EXISTS (SELECT 1 FROM source_remedy_link l WHERE l.snapshot_id = r.snapshot_id"
            + " AND l.resolved_row_key = r.row_key AND l.eligibility = 'ELIGIBLE')"
            + " FROM source_rubric r JOIN rubric_path p ON p.snapshot_id = r.snapshot_id AND p.row_key = r.row_key"
            + " WHERE r.snapshot_id = ? ORDER BY r.source_position";

    private final Connection connection;

    SqliteSnapshotQueries(Connection connection) {
        this.connection = connection;
    }

    @Override
    public List<SnapshotInfo> publishedSnapshots(DatasetId dataset) {
        try {
            return SnapshotRows.byDataset(connection, dataset.value()).stream().map(SnapshotRows.Row::info).toList();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read snapshots", e);
        }
    }

    @Override
    public void forEachCoverageRow(SnapshotRef ref, Consumer<CoverageRow> consumer) {
        try (PreparedStatement statement = connection.prepareStatement(COVERAGE_ROWS)) {
            statement.setLong(1, snapshotId(ref));
            try (ResultSet r = statement.executeQuery()) {
                while (r.next()) {
                    Long depth = Values.readLong(r, 6);
                    CoverageRow.Facts facts = new CoverageRow.Facts(!Text.isBlank(r.getString(8)),
                            Text.codePoints(r.getString(9)), Eligibility.valueOf(r.getString(7)) == Eligibility.QUARANTINED,
                            r.getBoolean(10));
                    consumer.accept(new CoverageRow(r.getString(1), r.getLong(2), r.getString(3),
                            PathKind.valueOf(r.getString(4)), r.getString(5), depth == null ? null : depth.intValue(),
                            facts));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read coverage rows", e);
        }
    }

    @Override
    public Map<String, String> chapterNames(SnapshotRef ref) {
        Map<String, String> names = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT native_id, name FROM source_chapter WHERE snapshot_id = ? ORDER BY source_position")) {
            statement.setLong(1, snapshotId(ref));
            try (ResultSet r = statement.executeQuery()) {
                while (r.next()) {
                    names.put(Values.display(Values.read(r, 1)), r.getString(2));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot read chapters", e);
        }
        return names;
    }

    @Override
    public void close() {
        SqliteWorkspace.closeQuietly(connection);
    }

    private long snapshotId(SnapshotRef ref) throws SQLException {
        return SnapshotRows.byRef(connection, ref).orElseThrow(
                () -> new IllegalStateException("snapshot is not published")).snapshotId();
    }
}
