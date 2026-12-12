package com.github.denrzv.repertorytranslator.application.importing;

import java.time.Instant;

/** The identity and content digest of an input file at one moment. */
public record Fingerprint(String sha256, long size, String fileKey, Instant lastModified) {

    /** Returns true when size, file key and modification time equal those of {@code other}. */
    public boolean sameMetadata(Fingerprint other) {
        return size == other.size && java.util.Objects.equals(fileKey, other.fileKey)
                && lastModified.equals(other.lastModified);
    }
}
