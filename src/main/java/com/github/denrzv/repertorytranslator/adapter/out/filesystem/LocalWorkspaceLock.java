package com.github.denrzv.repertorytranslator.adapter.out.filesystem;

import com.github.denrzv.repertorytranslator.application.importing.TemporaryFiles;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceLock;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * A held workspace lock and the managed temporary files it guards. Temporary files are created only as
 * {@code tmp/import-<UUID>.sqlite} with an exclusive create; cleanup deletes only reserved-name regular files.
 */
final class LocalWorkspaceLock implements WorkspaceLock, TemporaryFiles {

    private final Path workspace;
    private final FileChannel channel;
    private final FileLock lock;

    LocalWorkspaceLock(Path workspace, FileChannel channel, FileLock lock) {
        this.workspace = workspace;
        this.channel = channel;
        this.lock = lock;
    }

    @Override
    public TemporaryFiles temporaryFiles() {
        return this;
    }

    @Override
    public int removeAbandonedTemporaryFiles() {
        requireHeld();
        Path tmp = workspace.resolve(WorkspaceLayout.TMP);
        if (!Files.isDirectory(tmp, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        int removed = 0;
        try (Stream<Path> listing = Files.list(tmp)) {
            for (Path entry : listing.sorted().toList()) {
                if (isOwnedTemporaryFile(entry)) {
                    Files.delete(entry);
                    removed++;
                }
            }
        } catch (IOException e) {
            throw new WorkspaceRejected("cannot clean up the workspace tmp directory", e);
        }
        return removed;
    }

    @Override
    public Path create() {
        requireHeld();
        Path tmp = tmpDirectory();
        Path file = tmp.resolve("import-" + UUID.randomUUID() + ".sqlite");
        try {
            Files.newByteChannel(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS).close();
            return file;
        } catch (IOException e) {
            throw new WorkspaceRejected("cannot create a temporary file in the workspace", e);
        }
    }

    @Override
    public void delete(Path file) {
        if (!file.getParent().equals(workspace.resolve(WorkspaceLayout.TMP)) || !isOwnedTemporaryFile(file)) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        try {
            if (lock.isValid()) {
                lock.release();
            }
            channel.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Path tmpDirectory() {
        Path tmp = workspace.resolve(WorkspaceLayout.TMP);
        if (Files.isSymbolicLink(tmp)) {
            throw new WorkspaceRejected(LocalWorkspaceGuard.UNSAFE + "tmp is a symbolic link");
        }
        if (Files.isDirectory(tmp, LinkOption.NOFOLLOW_LINKS)) {
            return tmp;
        }
        try {
            if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                Files.createDirectory(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            } else {
                Files.createDirectory(tmp);
            }
            return tmp;
        } catch (IOException e) {
            throw new WorkspaceRejected("cannot create the workspace tmp directory", e);
        }
    }

    private static boolean isOwnedTemporaryFile(Path entry) {
        return WorkspaceLayout.TEMPORARY_NAME.matcher(entry.getFileName().toString()).matches()
                && Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS);
    }

    private void requireHeld() {
        if (!lock.isValid()) {
            throw new IllegalStateException("the workspace lock is not held");
        }
    }

}
