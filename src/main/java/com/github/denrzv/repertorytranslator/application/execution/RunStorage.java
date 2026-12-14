package com.github.denrzv.repertorytranslator.application.execution;

import java.nio.file.Path;

/** Opens run storage under the lock (migrating the workspace). */
public interface RunStorage {

    RunRepository openRunForWrite(Path workspace);
}
