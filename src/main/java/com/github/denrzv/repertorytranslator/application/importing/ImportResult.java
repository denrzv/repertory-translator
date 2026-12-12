package com.github.denrzv.repertorytranslator.application.importing;

/** The outcome of a successful import. */
public record ImportResult(Status status, SnapshotInfo snapshot) {

    /** Whether the snapshot was newly published or already registered. */
    public enum Status {
        IMPORTED,
        ALREADY_REGISTERED
    }
}
