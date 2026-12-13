package com.github.denrzv.repertorytranslator.application.planning;

import java.nio.file.Path;

/** Opens plan storage under the lock (migrating the workspace) or read-only without it. */
public interface PlanStorage {

    PlanStore openPlanForWrite(Path workspace);

    /**
     * @throws com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected when the workspace
     *     does not exist or needs migration
     */
    PlanQueries openPlanForRead(Path workspace);
}
