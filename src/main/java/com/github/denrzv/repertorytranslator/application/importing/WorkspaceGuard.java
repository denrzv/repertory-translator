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
     * Checks a workspace for a command without an input file: no managed entry may be a symbolic link and an
     * existing workspace path must be a directory. Creates nothing.
     *
     * @throws WorkspaceRejected when the workspace layout is unsafe
     */
    void checkWorkspace(Path workspace);

    /**
     * Checks that the workspace directory and its database exist, for commands that must not create a workspace.
     * Creates nothing.
     *
     * @throws WorkspaceRejected when no workspace exists at the path
     */
    void requireExisting(Path workspace);

    /**
     * Creates the workspace directory if needed and acquires the exclusive, non-blocking workspace lock.
     *
     * @throws WorkspaceRejected when another process or thread holds the lock
     */
    WorkspaceLock lock(Path workspace);
}
