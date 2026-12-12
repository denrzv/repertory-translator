package com.github.denrzv.repertorytranslator.adapter.out.filesystem;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceGuard;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceLock;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Workspace path safety and the exclusive {@code workspace.lock} (design D13). It never creates, renames or
 * deletes anything outside the workspace directory, and only ever opens the input for reading elsewhere.
 */
public final class LocalWorkspaceGuard implements WorkspaceGuard {

    static final String UNSAFE = "the workspace layout is unsafe: ";
    static final String LOCKED = "the workspace is in use by another process (workspace.lock is held)";

    @Override
    public void checkPaths(Path input, Path workspace) {
        Path realInput = realInput(input);
        Path realWorkspace = realPathOfPossiblyMissing(workspace);
        if (realInput.startsWith(realWorkspace)) {
            throw new InvalidRequest("the input lies inside the workspace");
        }
        if (!Files.exists(workspace, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (!Files.isDirectory(workspace)) {
            throw new WorkspaceRejected(UNSAFE + "the workspace path is not a directory");
        }
        List<Path> all = new ArrayList<>(fixedEntries(workspace));
        all.addAll(reservedTemporaryEntries(workspace));
        for (Path entry : all) {
            if (isSameFile(realInput, entry)) {
                throw new InvalidRequest("the workspace would alias the input through " + workspace.relativize(entry));
            }
        }
        checkedFixedEntries(workspace);
    }

    @Override
    public void checkWorkspace(Path workspace) {
        if (Files.exists(workspace, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(workspace)) {
            throw new WorkspaceRejected(UNSAFE + "the workspace path is not a directory");
        }
        if (Files.isDirectory(workspace)) {
            checkedFixedEntries(workspace);
        }
    }

    @Override
    public void requireExisting(Path workspace) {
        if (!Files.isDirectory(workspace)
                || !Files.isRegularFile(workspace.resolve(WorkspaceLayout.DATABASE), LinkOption.NOFOLLOW_LINKS)) {
            throw new WorkspaceRejected("no workspace was found at " + workspace);
        }
    }

    /**
     * Returns the fixed entries after checking that none is a symbolic link. Reserved-name entries in tmp that are
     * links were never created by the application; cleanup skips them.
     */
    private static List<Path> checkedFixedEntries(Path workspace) {
        List<Path> fixed = fixedEntries(workspace);
        for (Path entry : fixed) {
            if (Files.isSymbolicLink(entry)) {
                throw new WorkspaceRejected(UNSAFE + workspace.relativize(entry) + " is a symbolic link");
            }
        }
        return fixed;
    }

    @Override
    public WorkspaceLock lock(Path workspace) {
        try {
            Files.createDirectories(workspace);
        } catch (IOException e) {
            throw new WorkspaceRejected("cannot create the workspace directory", e);
        }
        Path lockFile = workspace.resolve(WorkspaceLayout.LOCK);
        if (Files.isSymbolicLink(lockFile)) {
            throw new WorkspaceRejected(UNSAFE + WorkspaceLayout.LOCK + " is a symbolic link");
        }
        FileChannel channel = null;
        try {
            channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS);
            FileLock lock = channel.tryLock();
            if (lock == null) {
                throw new WorkspaceRejected(LOCKED);
            }
            return new LocalWorkspaceLock(workspace, channel, lock);
        } catch (OverlappingFileLockException e) {
            closeQuietly(channel);
            throw new WorkspaceRejected(LOCKED, e);
        } catch (IOException e) {
            closeQuietly(channel);
            throw new WorkspaceRejected("cannot open " + WorkspaceLayout.LOCK, e);
        } catch (RuntimeException e) {
            closeQuietly(channel);
            throw e;
        }
    }

    private static Path realInput(Path input) {
        try {
            Path real = input.toRealPath();
            if (!Files.isRegularFile(real)) {
                throw new InvalidRequest("the input is not a regular file");
            }
            return real;
        } catch (NoSuchFileException e) {
            throw new InvalidRequest("the input file does not exist", e);
        } catch (IOException e) {
            throw new InvalidRequest("the input file cannot be accessed", e);
        }
    }

    /** The real path of {@code path}, or of its nearest existing ancestor with the remaining names appended. */
    static Path realPathOfPossiblyMissing(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        Path existing = absolute;
        while (existing != null && !Files.exists(existing)) {
            existing = existing.getParent();
        }
        if (existing == null) {
            return absolute;
        }
        try {
            return existing.toRealPath().resolve(existing.relativize(absolute));
        } catch (IOException e) {
            throw new WorkspaceRejected("cannot resolve the workspace path", e);
        }
    }

    /** The fixed-name managed entries that exist: database, journal, lock and {@code tmp}. */
    static List<Path> fixedEntries(Path workspace) {
        List<Path> entries = new ArrayList<>();
        for (String name : List.of(WorkspaceLayout.DATABASE, WorkspaceLayout.DATABASE_JOURNAL, WorkspaceLayout.LOCK,
                WorkspaceLayout.TMP)) {
            Path entry = workspace.resolve(name);
            if (Files.exists(entry, LinkOption.NOFOLLOW_LINKS)) {
                entries.add(entry);
            }
        }
        return entries;
    }

    /** The entries directly in a real {@code tmp} directory whose names match the reserved pattern. */
    static List<Path> reservedTemporaryEntries(Path workspace) {
        Path tmp = workspace.resolve(WorkspaceLayout.TMP);
        if (!Files.isDirectory(tmp, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<Path> listing = Files.list(tmp)) {
            return listing.filter(p -> WorkspaceLayout.TEMPORARY_NAME.matcher(p.getFileName().toString()).matches())
                    .sorted().toList();
        } catch (IOException e) {
            throw new WorkspaceRejected("cannot list the workspace tmp directory", e);
        }
    }

    private static boolean isSameFile(Path realInput, Path entry) {
        try {
            return Files.exists(entry) && Files.isSameFile(realInput, entry);
        } catch (IOException e) {
            throw new WorkspaceRejected("cannot compare the input with " + entry.getFileName(), e);
        }
    }

    private static void closeQuietly(FileChannel channel) {
        if (channel == null) {
            return;
        }
        try {
            channel.close();
        } catch (IOException ignored) {
            // The original failure is reported instead.
        }
    }
}
