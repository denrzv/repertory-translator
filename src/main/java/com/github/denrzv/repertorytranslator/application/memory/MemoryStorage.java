package com.github.denrzv.repertorytranslator.application.memory;

import java.nio.file.Path;

/** Opens the memory store under the lock (creating and migrating the workspace) or read-only without it. */
public interface MemoryStorage {

    /** Opens, creating if needed, and migrates the workspace. Call only under the lock. */
    MemoryStore openForWrite(Path workspace);

    /**
     * Opens an existing, migrated workspace read-only.
     *
     * @throws com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected when the workspace
     *     does not exist or needs migration
     */
    MemoryQueries openForMemoryRead(Path workspace);
}
