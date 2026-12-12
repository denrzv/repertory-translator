package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.importing.StagingWriter;
import com.github.denrzv.repertorytranslator.domain.source.ChapterRecord;
import com.github.denrzv.repertorytranslator.domain.source.ReferenceRecord;
import com.github.denrzv.repertorytranslator.domain.source.RemedyLinkRecord;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;
import com.github.denrzv.repertorytranslator.domain.source.SuppliedLocalization;
import com.github.denrzv.repertorytranslator.domain.source.graph.Anomaly;
import com.github.denrzv.repertorytranslator.domain.source.graph.LinkResolution;
import com.github.denrzv.repertorytranslator.domain.source.graph.RubricPath;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Buffers staging rows in prepared-statement batches and commits every {@link #BATCH_SIZE} rows, so no
 * transaction stays open across batches. Batches run in dependency order: chapters, rubrics, paths, links,
 * references, anomalies.
 */
final class SqliteStagingWriter implements StagingWriter {

    static final int BATCH_SIZE = 5_000;

    private enum Table {
        CHAPTER("INSERT INTO source_chapter (snapshot_id, source_position, native_id, name, supplied_name_ru, scope,"
                + " raw_json) VALUES (?, ?, ?, ?, ?, ?, ?)"),
        RUBRIC("INSERT INTO source_rubric (snapshot_id, row_key, source_position, native_id, parent_native_id,"
                + " chapter_native_id, level, ordinal, source_text, supplied_ru, supplied_comment_ru,"
                + " supplied_ru_source, scope, raw_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"),
        PATH("INSERT INTO rubric_path (snapshot_id, row_key, kind, parent_row_key, depth, ancestors_json,"
                + " path_digest, unresolved_reason, eligibility, quarantine_reasons_json)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"),
        LINK("INSERT INTO source_remedy_link (snapshot_id, source_position, rubric_native_id, remedy_native_id,"
                + " grade, author_code, flags, raw_json, resolved_row_key, resolution, eligibility,"
                + " quarantine_reasons_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"),
        REFERENCE("INSERT INTO source_reference_record (snapshot_id, table_name, source_position, record_json)"
                + " VALUES (?, ?, ?, ?)"),
        ANOMALY("INSERT INTO import_anomaly (snapshot_id, seq, type, row_keys_json, native_id, source_position,"
                + " detail) VALUES (?, ?, ?, ?, ?, ?, ?)");

        private final String sql;

        Table(String sql) {
            this.sql = sql;
        }
    }

    private final Connection connection;
    private final long snapshotId;
    private final Map<Table, PreparedStatement> statements = new EnumMap<>(Table.class);
    private int pending;
    private int commits;

    SqliteStagingWriter(Connection connection, long snapshotId) {
        this.connection = connection;
        this.snapshotId = snapshotId;
    }

    @Override
    public void chapter(ChapterRecord chapter) {
        add(Table.CHAPTER, s -> {
            s.setLong(2, chapter.sourcePosition());
            Values.bind(s, 3, chapter.nativeId());
            s.setString(4, chapter.name());
            s.setString(5, chapter.suppliedNameRu());
            s.setString(6, chapter.scope());
            s.setString(7, JsonCodec.fields(chapter.fields()));
        });
    }

    @Override
    public void rubric(SourceRubric rubric) {
        add(Table.RUBRIC, s -> {
            s.setString(2, rubric.rowKey().value());
            s.setLong(3, rubric.sourcePosition());
            Values.bind(s, 4, rubric.hierarchy().nativeId());
            Values.bind(s, 5, rubric.hierarchy().parentNativeId());
            Values.bind(s, 6, rubric.hierarchy().chapterNativeId());
            Values.bindLong(s, 7, rubric.hierarchy().level());
            Values.bindLong(s, 8, rubric.hierarchy().ordinal());
            s.setString(9, rubric.sourceText());
            SuppliedLocalization supplied = rubric.supplied();
            s.setString(10, supplied.label());
            s.setString(11, supplied.comment());
            s.setString(12, supplied.sourceTag());
            s.setString(13, rubric.scope());
            s.setString(14, JsonCodec.fields(rubric.fields()));
        });
    }

    @Override
    public void path(RubricPath path) {
        add(Table.PATH, s -> {
            s.setString(2, path.rowKey().value());
            s.setString(3, path.kind().name());
            RowKey parent = path.lineage().parentRowKey();
            s.setString(4, parent == null ? null : parent.value());
            Values.bindLong(s, 5, path.lineage().depth() == null ? null : path.lineage().depth().longValue());
            s.setString(6, JsonCodec.strings(path.lineage().ancestors().stream().map(RowKey::value).toList()));
            s.setString(7, path.pathDigest());
            s.setString(8, path.unresolvedReason() == null ? null : path.unresolvedReason().name());
            s.setString(9, path.quarantine().eligibility().name());
            s.setString(10, JsonCodec.strings(path.quarantine().names()));
        });
    }

    @Override
    public void remedyLink(RemedyLinkRecord link, LinkResolution resolution) {
        add(Table.LINK, s -> {
            s.setLong(2, link.sourcePosition());
            Values.bind(s, 3, link.rubricNativeId());
            Values.bind(s, 4, link.remedyNativeId());
            Values.bind(s, 5, link.grade());
            Values.bind(s, 6, link.authorCode());
            Values.bind(s, 7, link.flags());
            s.setString(8, JsonCodec.fields(link.fields()));
            s.setString(9, resolution.resolvedRowKey() == null ? null : resolution.resolvedRowKey().value());
            s.setString(10, resolution.status().name());
            s.setString(11, resolution.quarantine().eligibility().name());
            s.setString(12, JsonCodec.strings(resolution.quarantine().names()));
        });
    }

    @Override
    public void reference(ReferenceRecord reference) {
        add(Table.REFERENCE, s -> {
            s.setString(2, reference.tableName());
            s.setLong(3, reference.sourcePosition());
            s.setString(4, JsonCodec.fields(reference.fields()));
        });
    }

    @Override
    public void anomaly(int sequence, Anomaly anomaly) {
        add(Table.ANOMALY, s -> {
            s.setInt(2, sequence);
            s.setString(3, anomaly.type().name());
            s.setString(4, JsonCodec.strings(anomaly.rowKeys().stream().map(RowKey::value).toList()));
            Values.bind(s, 5, anomaly.nativeId());
            s.setLong(6, anomaly.sourcePosition());
            s.setString(7, anomaly.detail());
        });
    }

    @Override
    public void flush() {
        if (pending == 0) {
            return;
        }
        try {
            for (Table table : Table.values()) {
                PreparedStatement statement = statements.get(table);
                if (statement != null) {
                    statement.executeBatch();
                }
            }
            connection.commit();
            commits++;
            pending = 0;
        } catch (SQLException e) {
            rollbackQuietly();
            throw new IllegalStateException("cannot write a staging batch", e);
        }
    }

    /** Closes the prepared statements. */
    void close() {
        List<PreparedStatement> open = new ArrayList<>(statements.values());
        statements.clear();
        open.forEach(SqliteWorkspace::closeQuietly);
    }

    int commits() {
        return commits;
    }

    @FunctionalInterface
    private interface Binder {
        void bind(PreparedStatement statement) throws SQLException;
    }

    private void add(Table table, Binder binder) {
        try {
            PreparedStatement statement = statements.get(table);
            if (statement == null) {
                statement = connection.prepareStatement(table.sql);
                statements.put(table, statement);
            }
            statement.setLong(1, snapshotId);
            binder.bind(statement);
            statement.addBatch();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot buffer a staging row", e);
        } catch (UncheckedIOException e) {
            throw new IllegalStateException("cannot encode a staging row", e);
        }
        if (++pending >= BATCH_SIZE) {
            flush();
        }
    }

    private void rollbackQuietly() {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // The original failure is reported instead.
        }
    }
}
