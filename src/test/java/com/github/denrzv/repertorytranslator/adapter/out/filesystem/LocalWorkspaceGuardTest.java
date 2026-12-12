package com.github.denrzv.repertorytranslator.adapter.out.filesystem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceLock;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalWorkspaceGuardTest {

    private static final String RESERVED = "import-00000000-0000-0000-0000-000000000000.sqlite";

    @TempDir
    Path root;

    private final LocalWorkspaceGuard guard = new LocalWorkspaceGuard();
    private Path inputDir;
    private Path input;
    private Path workspace;

    @BeforeEach
    void setUp() throws IOException {
        inputDir = Files.createDirectory(root.resolve("data"));
        input = Files.writeString(inputDir.resolve("input.jsonl"), "{}\n", StandardCharsets.UTF_8);
        workspace = root.resolve("ws");
    }

    private static List<String> listing(Path dir) throws IOException {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void validInputAndMissingWorkspacePassWithoutCreatingAnything() {
        guard.checkPaths(input, workspace);

        assertThat(workspace).doesNotExist();
    }

    @Test
    void missingInputIsInvalid() {
        assertThatThrownBy(() -> guard.checkPaths(inputDir.resolve("nope.jsonl"), workspace))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("does not exist");
    }

    @Test
    void symbolicLinkFromDatabaseToInputIsAlias() throws IOException {
        Files.createDirectory(workspace);
        Files.createSymbolicLink(workspace.resolve(WorkspaceLayout.DATABASE), input);

        assertThatThrownBy(() -> guard.checkPaths(input, workspace))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("alias the input");
        assertThat(listing(workspace)).containsExactly(WorkspaceLayout.DATABASE);
        assertThat(input).hasContent("{}");
    }

    @Test
    void hardLinkFromDatabaseToInputIsAlias() throws IOException {
        Files.createDirectory(workspace);
        Files.createLink(workspace.resolve(WorkspaceLayout.DATABASE), input);

        assertThatThrownBy(() -> guard.checkPaths(input, workspace))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("alias the input");
        assertThat(listing(workspace)).containsExactly(WorkspaceLayout.DATABASE);
    }

    @Test
    void inputInsideTmpIsInsideWorkspace() throws IOException {
        Path tmp = Files.createDirectories(workspace.resolve(WorkspaceLayout.TMP));
        Path inside = Files.writeString(tmp.resolve(RESERVED), "x");

        assertThatThrownBy(() -> guard.checkPaths(inside, workspace))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("inside the workspace");
        assertThat(inside).exists().hasContent("x");
    }

    @Test
    void workspaceLinkedToInputDirectoryIsRejected() throws IOException {
        Files.createSymbolicLink(workspace, inputDir);

        assertThatThrownBy(() -> guard.checkPaths(input, workspace)).isInstanceOf(InvalidRequest.class);
        assertThat(listing(inputDir)).containsExactly("input.jsonl");
    }

    @Test
    void missingWorkspaceBelowLinkedAncestorResolvesThroughTheLink() throws IOException {
        Path link = Files.createSymbolicLink(root.resolve("link"), inputDir);

        assertThat(LocalWorkspaceGuard.realPathOfPossiblyMissing(link.resolve("new-ws")))
                .isEqualTo(inputDir.toRealPath().resolve("new-ws"));
        guard.checkPaths(input, link.resolve("new-ws"));
        assertThat(listing(inputDir)).containsExactly("input.jsonl");
    }

    @Test
    void linkedTmpMakesWorkspaceUnsafe() throws IOException {
        Path elsewhere = Files.createDirectory(root.resolve("elsewhere"));
        Files.createDirectory(workspace);
        Files.createSymbolicLink(workspace.resolve(WorkspaceLayout.TMP), elsewhere);

        assertThatThrownBy(() -> guard.checkPaths(input, workspace))
                .isInstanceOf(WorkspaceRejected.class).hasMessageContaining("unsafe");
        assertThat(listing(elsewhere)).isEmpty();
    }

    @Test
    void workspacePathThatIsAFileIsRejected() throws IOException {
        Files.writeString(workspace, "not a directory");

        assertThatThrownBy(() -> guard.checkPaths(input, workspace)).isInstanceOf(WorkspaceRejected.class);
    }

    @Test
    void cleanupRemovesOnlyOwnedTemporaryFiles() throws IOException {
        Path outside = Files.writeString(root.resolve("outside.txt"), "keep");
        Path tmp = Files.createDirectories(workspace.resolve(WorkspaceLayout.TMP));
        Files.writeString(tmp.resolve("notes.txt"), "notes");
        Path linked = Files.createSymbolicLink(tmp.resolve(RESERVED), outside);
        Path owned = Files.writeString(tmp.resolve("import-11111111-1111-1111-1111-111111111111.sqlite"), "stale");
        Files.createDirectory(tmp.resolve("import-22222222-2222-2222-2222-222222222222.sqlite"));

        guard.checkPaths(input, workspace);
        try (WorkspaceLock lock = guard.lock(workspace)) {
            assertThat(lock.removeAbandonedTemporaryFiles()).isEqualTo(1);
        }

        assertThat(owned).doesNotExist();
        assertThat(tmp.resolve("notes.txt")).hasContent("notes");
        assertThat(Files.isSymbolicLink(linked)).isTrue();
        assertThat(outside).hasContent("keep");
        assertThat(tmp.resolve("import-22222222-2222-2222-2222-222222222222.sqlite")).isDirectory();
    }

    @Test
    void temporaryFilesUseReservedNamesInsideTmp() {
        try (WorkspaceLock lock = guard.lock(workspace)) {
            Path file = lock.temporaryFiles().create();

            assertThat(file.getParent()).isEqualTo(workspace.resolve(WorkspaceLayout.TMP));
            assertThat(WorkspaceLayout.TEMPORARY_NAME.matcher(file.getFileName().toString()).matches()).isTrue();
            lock.temporaryFiles().delete(file);
            assertThat(file).doesNotExist();
        }
    }

    @Test
    void secondThreadFindsLockHeld() throws Exception {
        WorkspaceLock held = guard.lock(workspace);
        try {
            CompletableFuture<Throwable> other = CompletableFuture.supplyAsync(() -> {
                try {
                    guard.lock(workspace).close();
                    return null;
                } catch (RuntimeException e) {
                    return e;
                }
            });

            assertThat(other.get()).isInstanceOf(WorkspaceRejected.class).hasMessageContaining("in use");
        } finally {
            held.close();
        }
        try (WorkspaceLock again = guard.lock(workspace)) {
            assertThat(again).isNotNull();
        }
    }
}
