package com.github.denrzv.repertorytranslator.application.coverage;

import java.nio.file.Path;

/** Opens an existing workspace read-only, without taking the lock and without creating anything. */
public interface SnapshotQueriesFactory {

    /**
     * @throws com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected when the workspace
     *     does not exist, needs migration or has an altered migration history
     */
    SnapshotQueries openForRead(Path workspace);
}
