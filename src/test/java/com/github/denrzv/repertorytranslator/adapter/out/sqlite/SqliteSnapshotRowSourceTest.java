package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.Registration;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotStore;
import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.application.memory.SourceRow;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import com.github.denrzv.repertorytranslator.support.SynthesisFixture;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteSnapshotRowSourceTest {

    private static final DatasetId DATASET = new DatasetId("synthesis-fixture");

    @TempDir
    Path directory;

    private final SqliteWorkspaceStorage storage = new SqliteWorkspaceStorage(SqliteWorkspaceTest.CLOCK);

    @Test
    void rowsFollowSourceOrderWithAncestorTexts() throws IOException {
        Path workspace = importFixture();
        List<SourceRow> rows = new ArrayList<>();
        try (MemoryQueries queries = storage.openForMemoryRead(workspace)) {
            SnapshotInfo snapshot = queries.publishedSnapshots(DATASET).getFirst();
            queries.forEachSourceRow(snapshot.ref(), rows::add);
        }

        assertThat(rows).extracting(SourceRow::rowKey).doesNotHaveDuplicates();
        SourceRow stitching = row(rows, "Stitching");
        assertThat(stitching.kind()).isEqualTo(PathKind.RESOLVED);
        assertThat(stitching.ancestors()).containsExactly("Head", "Pain");
        assertThat(stitching.suppliedLabel()).isEqualTo("Колющая");
        assertThat(stitching.suppliedTag()).isEqualTo("test text");
        assertThat(stitching.scope()).isEqualTo("MAIN");
        assertThat(row(rows, "Head").ancestors()).isEmpty();
        assertThat(row(rows, "Personal root").scope()).startsWith("CHAPTER:");
        assertThat(rows).filteredOn(SourceRow::quarantined).isNotEmpty();
    }

    @Test
    void unresolvedRowsHaveNoAncestors() {
        Path workspace = directory.resolve("ws");
        TestImports.importFile("jsonl", "demo", Path.of("src/test/resources/fixtures/jsonl/anomalies.jsonl"),
                workspace);
        List<SourceRow> rows = new ArrayList<>();
        try (MemoryQueries queries = storage.openForMemoryRead(workspace)) {
            queries.forEachSourceRow(queries.publishedSnapshots(new DatasetId("demo")).getFirst().ref(), rows::add);
        }
        assertThat(rows).filteredOn(r -> r.kind() == PathKind.UNRESOLVED).extracting(SourceRow::rowKey)
                .contains("c", "g", "m");
        assertThat(rows).filteredOn(r -> r.kind() == PathKind.UNRESOLVED)
                .allSatisfy(r -> assertThat(r.ancestors()).isEmpty());
        assertThat(rows).filteredOn(r -> r.rowKey().equals("child")).singleElement()
                .satisfies(r -> assertThat(r.ancestors()).containsExactly("Root"));
    }

    @Test
    void onlyPublishedSnapshotsAreRead() throws IOException {
        Path workspace = importFixture();
        SnapshotRef staged = new SnapshotRef(DATASET, "jsonl", 1, "2".repeat(64));
        try (SnapshotStore store = storage.openForImport(workspace)) {
            store.createStaging(staged, new SnapshotInfo.Input(staged.inputSha256(), 1, "f.jsonl"),
                    new Registration(null, null, Rights.DEFAULT));
        }
        try (MemoryQueries queries = storage.openForMemoryRead(workspace)) {
            assertThat(queries.allPublishedSnapshots()).extracting(SnapshotInfo::ref).doesNotContain(staged)
                    .hasSize(1);
            assertThat(queries.publishedSnapshot(staged)).isEmpty();
            assertThatThrownBy(() -> queries.forEachSourceRow(staged, r -> { }))
                    .hasMessageContaining("not published");
        }
    }

    private Path importFixture() throws IOException {
        Path input = SynthesisFixture.base().buildIn(Files.createDirectory(directory.resolve("data")));
        Path workspace = directory.resolve("ws");
        TestImports.importFile("synthesis", DATASET.value(), input, workspace);
        return workspace;
    }

    private static SourceRow row(List<SourceRow> rows, String sourceText) {
        return rows.stream().filter(r -> r.sourceText().equals(sourceText)).findFirst().orElseThrow();
    }
}
