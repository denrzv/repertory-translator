package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import java.util.Objects;
import java.util.Set;

/**
 * What a reader reports after reading: the structure kind, source language and schema fingerprint, the SHA-256
 * of the bytes it consumed, the native IDs of other datasets in the same input and how many of their records
 * it skipped.
 */
public record SourceDescription(StructureKind structureKind, String sourceLanguage, String schemaFingerprint,
        String consumedSha256, Set<NativeId> foreignNativeIds, long otherDatasetRecords) {

    public SourceDescription {
        Objects.requireNonNull(structureKind, "structureKind");
        Objects.requireNonNull(sourceLanguage, "sourceLanguage");
        Objects.requireNonNull(schemaFingerprint, "schemaFingerprint");
        Objects.requireNonNull(consumedSha256, "consumedSha256");
        foreignNativeIds = Set.copyOf(foreignNativeIds);
    }
}
