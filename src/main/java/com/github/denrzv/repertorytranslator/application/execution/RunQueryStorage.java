package com.github.denrzv.repertorytranslator.application.execution;

import java.nio.file.Path;

/** Opens read-only run queries on an existing workspace without creating or migrating it. */
public interface RunQueryStorage {

    RunQueries openRunForRead(Path workspace);
}
