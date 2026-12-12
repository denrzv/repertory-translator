package com.github.denrzv.repertorytranslator.application.importing;

import java.nio.file.Path;

/** Path safety and the exclusive workspace lock (design D13). */
public interface WorkspaceGuard {

    /**
     * Checks that {@code input} is a regular file outside the workspace that aliases no managed file, and that no
     * managed entry is a symbolic link. Creates nothing.
     *
     * @throws InvalidRequest when the input is missing, inside the workspace or aliases a managed file
     * @throws WorkspaceRejected when the workspace layout is unsafe
     */
    void checkPaths(Path input, Path workspace);

    /**
     * Creates the workspace directory if needed and acquires the exclusive, non-blocking workspace lock.
     *
     * @throws WorkspaceRejected when another process or thread holds the lock
     */
    WorkspaceLock lock(Path workspace);
}
