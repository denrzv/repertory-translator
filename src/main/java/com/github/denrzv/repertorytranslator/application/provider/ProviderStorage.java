package com.github.denrzv.repertorytranslator.application.provider;

import java.nio.file.Path;

/** Opens provider reads on an existing workspace, read-only and without the lock. */
public interface ProviderStorage {

    /**
     * @throws com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected when the workspace
     *     does not exist or needs migration
     */
    ProviderQueries openProviderForRead(Path workspace);
}
