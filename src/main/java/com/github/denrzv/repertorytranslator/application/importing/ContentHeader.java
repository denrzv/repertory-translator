package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;

/**
 * The header of the content digest (design D7). It has no input digest, size, file name, rights or time, so
 * equal logical content gives an equal digest whatever the file bytes.
 */
public record ContentHeader(String datasetId, String adapterId, int adapterVersion, StructureKind structureKind,
        String sourceLanguage, String schemaFingerprint) {

    /** Returns the header of the snapshot {@code ref} with the reader's {@code description}. */
    public static ContentHeader of(SnapshotRef ref, SourceDescription description) {
        return new ContentHeader(ref.dataset().value(), ref.adapterId(), ref.adapterVersion(),
                description.structureKind(), description.sourceLanguage(), description.schemaFingerprint());
    }
}
