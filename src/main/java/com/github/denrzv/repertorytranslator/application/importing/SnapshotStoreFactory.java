package com.github.denrzv.repertorytranslator.application.importing;

import java.nio.file.Path;

/** Opens the workspace store for an import, creating and migrating it if needed. Call only under the lock. */
public interface SnapshotStoreFactory {

    /**
     * @throws WorkspaceRejected when the migration history is altered or from a newer application version
     */
    SnapshotStore openForImport(Path workspace);
}
