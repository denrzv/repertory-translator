package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;

/** A published snapshot as stored: reference, input, source description, registration and counts. */
public record SnapshotInfo(SnapshotRef ref, Input input, Source source, Registration registration,
        SnapshotCounts counts, String importedAt) {

    /** The registered input file: digest, size and file name without directory. */
    public record Input(String sha256, long size, String fileName) {
    }

    /** The stored source description and content digest. */
    public record Source(StructureKind structureKind, String sourceLanguage, String schemaFingerprint,
            String contentDigest, String contentDigestVersion) {
    }
}
