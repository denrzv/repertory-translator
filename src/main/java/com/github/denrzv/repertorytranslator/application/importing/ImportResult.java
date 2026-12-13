package com.github.denrzv.repertorytranslator.application.importing;

/**
 * The outcome of a successful import, with the memory reconciliation published with a new snapshot, or null when
 * no stored evidence disagreed with it.
 */
public record ImportResult(Status status, SnapshotInfo snapshot, MemoryReconciliation reconciliation) {

    public ImportResult(Status status, SnapshotInfo snapshot) {
        this(status, snapshot, null);
    }

    /** Whether the snapshot was newly published or already registered. */
    public enum Status {
        IMPORTED,
        ALREADY_REGISTERED
    }
}
