package com.github.denrzv.repertorytranslator.application.importing;

/** A held workspace lock. Managed temporary files may be created and cleaned up only while it is held. */
public interface WorkspaceLock extends AutoCloseable {

    /** Returns the managed temporary files of this workspace. */
    TemporaryFiles temporaryFiles();

    /** Removes abandoned managed temporary files and returns how many were removed. */
    int removeAbandonedTemporaryFiles();

    /** Releases the lock. */
    @Override
    void close();
}
