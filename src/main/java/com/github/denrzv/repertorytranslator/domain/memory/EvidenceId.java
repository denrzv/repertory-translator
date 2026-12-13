package com.github.denrzv.repertorytranslator.domain.memory;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.List;
import java.util.Objects;

/**
 * The canonical evidence identity (design D4): the lowercase hex SHA-256 of the {@code canon-v1} encoding of
 * the TEXT list {@code ["tm-evidence-id-v1", origin, snapshotRef, rowKey, targetText]}, with the target text
 * verbatim. The evidence rule version is deliberately not part of it. This is the only implementation; build,
 * export and import all call it.
 */
public final class EvidenceId {

    /** The identity encoding version. */
    public static final String VERSION = "tm-evidence-id-v1";

    private EvidenceId() {
    }

    public static String of(Origin origin, String snapshotRef, String rowKey, String targetText) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(snapshotRef, "snapshotRef");
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(targetText, "targetText");
        return CanonicalEncoder.sha256()
                .textList(List.of(VERSION, origin.name(), snapshotRef, rowKey, targetText)).hexDigest();
    }
}
