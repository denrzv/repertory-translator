package com.github.denrzv.repertorytranslator.application.importing;

import java.nio.file.Path;

/** Creates and deletes managed temporary files inside the workspace while the workspace lock is held. */
public interface TemporaryFiles {

    /** Creates a new, empty managed temporary file with a reserved name and returns its path. */
    Path create();

    /** Deletes a managed temporary file created by {@link #create()}, if it still exists. */
    void delete(Path file);
}
