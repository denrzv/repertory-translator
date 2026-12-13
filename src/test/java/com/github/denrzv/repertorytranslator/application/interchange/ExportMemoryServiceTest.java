package com.github.denrzv.repertorytranslator.application.interchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExportMemoryServiceTest {

    private static final String THEIRS = "theirs";
    private static final String MEMORY_JSONL = "memory.jsonl";

    @TempDir
    Path directory;

    private Path workspace;
    private Path out;

    @BeforeEach
    void buildTwoDatasets() throws IOException {
        workspace = directory.resolve("ws");
        TestMemory.importMemoryFixture("mem-a", workspace, "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", workspace);
        TestMemory.importMemoryFixture("mem-flat", workspace);
        TestMemory.build("mem-flat", workspace);
        out = Files.createDirectory(directory.resolve("out"));
    }

    @Test
    void exportWritesOnlyItsOutputAndIsDeterministic() throws IOException {
        ExportResult first = TestMemory.export(workspace, out.resolve(MEMORY_JSONL), null);
        assertThat(out.toFile().list()).containsExactly(MEMORY_JSONL);
        TestMemory.export(workspace, out.resolve("again.jsonl"), null);
        assertThat(Files.readAllBytes(out.resolve("again.jsonl")))
                .isEqualTo(Files.readAllBytes(out.resolve(MEMORY_JSONL)));
        assertThat(first.revision()).isEqualTo(2);
        assertThat(first.exported()).isEqualTo(first.notRedistributable()).isPositive();
        assertThat(first.excludedByScope()).isZero();
    }

    @Test
    void existingOutputRefused() throws IOException {
        Path existing = Files.writeString(out.resolve("out.jsonl"), THEIRS);
        assertThatThrownBy(() -> TestMemory.export(workspace, existing, null)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("the output exists");
        assertThat(Files.readString(existing)).isEqualTo(THEIRS);
    }

    @Test
    void outputInsideTheWorkspaceRefused() {
        assertThatThrownBy(() -> TestMemory.export(workspace, workspace.resolve("tmp/m.jsonl"), null))
                .isInstanceOf(InvalidRequest.class);
        assertThatThrownBy(() -> TestMemory.export(workspace, workspace.resolve("m.jsonl"), null))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("inside the workspace");
        assertThat(workspace.resolve("m.jsonl")).doesNotExist();
    }

    @Test
    void narrowingAndSourceSelection() throws IOException, SQLException {
        long flat = TestImports.rows(workspace, "SELECT 1 FROM memory_evidence WHERE dataset_id = 'mem-flat'")
                .size();
        ExportResult narrowed = TestMemory.export(workspace, out.resolve("n.jsonl"), "dataset:mem-b");
        assertThat(narrowed.excludedByScope()).isEqualTo(flat);
        List<String> lines = Files.readAllLines(out.resolve("n.jsonl"));
        assertThat(lines.subList(1, lines.size() - 1)).isNotEmpty()
                .allSatisfy(l -> assertThat(l).contains("\"reuseScope\":\"DATASET:mem-b\"",
                        "\"datasetId\":\"mem-a\""));

        ExportResult selected = TestMemory.export(workspace, out.resolve("s.jsonl"), null, "mem-flat");
        assertThat(selected.exported()).isEqualTo(flat);
        assertThat(Files.readString(out.resolve("s.jsonl"))).doesNotContain("\"datasetId\":\"mem-a\"")
                .contains("\"reuseScope\":\"DATASET:mem-flat\"");
        assertThatThrownBy(() -> TestMemory.export(workspace, out.resolve("x.jsonl"), "mem-b"))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("dataset:<id>");
    }

    @Test
    void destinationCreatedDuringExport() throws IOException {
        Path target = out.resolve("out.jsonl");
        ExportMemoryService service = new ExportMemoryService(TestMemory.STORAGE, TestMemory.BUNDLES, () -> {
            try {
                Files.writeString(target, THEIRS);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        assertThatThrownBy(() -> service.export(new ExportRequest(target, List.of(), null, workspace)))
                .isInstanceOf(InputRejected.class).hasMessageContaining("the output exists");
        assertThat(Files.readString(target)).isEqualTo(THEIRS);
        assertThat(out.toFile().list()).containsExactly("out.jsonl");
    }

    @Test
    void failedExportLeavesNoFile() {
        Path target = out.resolve("out.jsonl");
        ExportMemoryService service = new ExportMemoryService(TestMemory.STORAGE, TestMemory.BUNDLES, () -> {
            throw new IllegalStateException("injected");
        });
        assertThatThrownBy(() -> service.export(new ExportRequest(target, List.of(), null, workspace)))
                .hasMessage("injected");
        assertThat(out.toFile().list()).isEmpty();
    }
}
