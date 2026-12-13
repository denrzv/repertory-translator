package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static com.github.denrzv.repertorytranslator.support.TestImports.rows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.coverage.SnapshotQueries;
import com.github.denrzv.repertorytranslator.application.importing.ContentHeader;
import com.github.denrzv.repertorytranslator.application.importing.Registration;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotCounts;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotStore;
import com.github.denrzv.repertorytranslator.application.importing.SourceDescription;
import com.github.denrzv.repertorytranslator.domain.coverage.Scope;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Field;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.domain.source.RubricHierarchy;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import com.github.denrzv.repertorytranslator.domain.source.SuppliedLocalization;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.Quarantine;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import com.github.denrzv.repertorytranslator.domain.source.graph.RubricPath;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteSnapshotStoreTest {

    private static final DatasetId DEMO = new DatasetId("demo");

    @TempDir
    Path workspace;

    private final SqliteWorkspaceStorage storage = new SqliteWorkspaceStorage(SqliteWorkspaceTest.CLOCK);

    private static SnapshotRef ref(char digit) {
        return new SnapshotRef(DEMO, "jsonl", 1, String.valueOf(digit).repeat(64));
    }

    private static SourceRubric rubric(int i) {
        TypedValue id = TypedValue.ofText(Integer.toString(i));
        return new SourceRubric(new RowKey("r" + i), i, new RubricHierarchy(new NativeId(id), null, null, null, null),
                "text " + i, SuppliedLocalization.NONE, Scope.ALL,
                List.of(new Field("rubricId", id), new Field("sourceText", TypedValue.ofText("text " + i))));
    }

    private static RubricPath path(int i) {
        return new RubricPath(new RowKey("r" + i), PathKind.FLAT, RubricPath.Lineage.NONE, null, null, Quarantine.NONE);
    }

    private static final SourceDescription DESCRIPTION = new SourceDescription(StructureKind.FLAT_PATH, "en",
            "f".repeat(64), "1".repeat(64), Set.of(), 0);

    private static SnapshotCounts counts(long rubrics) {
        return new SnapshotCounts(rubrics, 0, 0, 0, 0, new SnapshotCounts.Quarantined(0, 0), Map.of());
    }

    private long stage(SnapshotStore store, char digit, int rows) {
        long id = store.createStaging(ref(digit), new SnapshotInfo.Input(ref(digit).inputSha256(), 10, "f.jsonl"),
                new Registration(null, null, Rights.DEFAULT));
        var writer = store.writer(id);
        for (int i = 1; i <= rows; i++) {
            writer.rubric(rubric(i));
        }
        for (int i = 1; i <= rows; i++) {
            writer.path(path(i));
        }
        writer.flush();
        return id;
    }

    @Test
    void largeStagingCommitsInBatchesAndStaysInvisibleUntilPublish() {
        try (SnapshotStore store = storage.openForImport(workspace)) {
            long id = store.createStaging(ref('1'), new SnapshotInfo.Input(ref('1').inputSha256(), 10, "f.jsonl"),
                    new Registration(null, null, Rights.DEFAULT));
            SqliteStagingWriter writer = (SqliteStagingWriter) store.writer(id);
            for (int i = 1; i <= 12_000; i++) {
                writer.rubric(rubric(i));
            }

            assertThat(writer.commits()).isEqualTo(2);
            try (SnapshotQueries queries = storage.openForRead(workspace)) {
                assertThat(queries.publishedSnapshots(DEMO)).isEmpty();
            }
            assertThat(store.findPublished(ref('1'))).isEmpty();

            for (int i = 1; i <= 12_000; i++) {
                writer.path(path(i));
            }
            writer.flush();
            assertThat(writer.commits()).isGreaterThan(2);
            store.publish(id, DESCRIPTION, store.contentDigest(id, ContentHeader.of(ref('1'), DESCRIPTION)), counts(12_000), java.util.Optional.empty());

            try (SnapshotQueries queries = storage.openForRead(workspace)) {
                assertThat(queries.publishedSnapshots(DEMO)).extracting(SnapshotInfo::ref).containsExactly(ref('1'));
                List<String> keys = new ArrayList<>();
                queries.forEachCoverageRow(ref('1'), row -> keys.add(row.rowKey()));
                assertThat(keys).hasSize(12_000);
            }
            assertThat(store.findPublished(ref('1'))).isPresent();
        }
    }

    @Test
    void abandonedStagingIsRemovedAndPublishedIsKept() {
        try (SnapshotStore store = storage.openForImport(workspace)) {
            long published = stage(store, '1', 3);
            store.publish(published, DESCRIPTION, store.contentDigest(published, ContentHeader.of(ref('1'), DESCRIPTION)),
                    counts(3), java.util.Optional.empty());
            stage(store, '2', 7_000);
        }
        try (SnapshotStore store = storage.openForImport(workspace)) {
            assertThat(store.removeAbandonedStaging()).isEqualTo(1);
            assertThat(store.removeAbandonedStaging()).isZero();
            assertThat(store.findPublished(ref('1'))).isPresent();
        }
        try (SnapshotQueries queries = storage.openForRead(workspace)) {
            assertThat(queries.publishedSnapshots(DEMO)).hasSize(1);
        }
    }

    @Test
    void contentDigestIgnoresInputDigestAndRegistration() {
        String first;
        String second;
        try (SnapshotStore store = storage.openForImport(workspace)) {
            long a = stage(store, '1', 5);
            long b = stage(store, '2', 5);
            first = store.contentDigest(a, ContentHeader.of(ref('1'), DESCRIPTION));
            second = store.contentDigest(b, ContentHeader.of(ref('2'), DESCRIPTION));
        }
        assertThat(first).hasSize(64).isEqualTo(second);
    }

    @Test
    void discardingAPublishedSnapshotIsRefusedAndChangesNothing() throws SQLException {
        try (SnapshotStore store = storage.openForImport(workspace)) {
            long id = stage(store, '1', 7_000);
            store.publish(id, DESCRIPTION, store.contentDigest(id, ContentHeader.of(ref('1'), DESCRIPTION)),
                    counts(7_000), java.util.Optional.empty());
            List<String> before = snapshotState();

            assertThatThrownBy(() -> store.discard(id)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("PUBLISHED");

            assertThat(snapshotState()).isEqualTo(before);
            assertThat(store.findPublished(ref('1'))).isPresent();
        }
    }

    @Test
    void discardingAMissingSnapshotIsANoOp() {
        try (SnapshotStore store = storage.openForImport(workspace)) {
            long published = stage(store, '1', 2);
            store.publish(published, DESCRIPTION,
                    store.contentDigest(published, ContentHeader.of(ref('1'), DESCRIPTION)), counts(2), java.util.Optional.empty());

            store.discard(published + 100);

            assertThat(store.findPublished(ref('1'))).isPresent();
        }
    }

    @Test
    void discardingStagingKeepsOtherPublishedSnapshotsAndRemovesEveryStagedRow() throws SQLException {
        try (SnapshotStore store = storage.openForImport(workspace)) {
            long published = stage(store, '1', 3);
            store.publish(published, DESCRIPTION,
                    store.contentDigest(published, ContentHeader.of(ref('1'), DESCRIPTION)), counts(3), java.util.Optional.empty());
            List<String> before = snapshotState();
            long staging = stage(store, '2', 7_000);

            store.discard(staging);

            assertThat(snapshotState()).isEqualTo(before);
        }
    }

    /** Every snapshot row and the per-snapshot row counts of each staged table. */
    private List<String> snapshotState() throws SQLException {
        List<String> state = new ArrayList<>(rows(workspace,
                "SELECT * FROM dataset_snapshot ORDER BY snapshot_id"));
        for (String table : List.of("source_rubric", "rubric_path", "import_anomaly", "source_remedy_link",
                "source_reference_record", "source_chapter")) {
            state.addAll(rows(workspace, "SELECT '" + table
                    + "', snapshot_id, count(*) FROM " + table + " GROUP BY snapshot_id ORDER BY snapshot_id"));
        }
        state.addAll(rows(workspace,
                "SELECT dataset_id FROM dataset ORDER BY dataset_id"));
        return state;
    }
}
