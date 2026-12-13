package com.github.denrzv.repertorytranslator.application.interchange;

import java.nio.file.Path;

/**
 * The export summary: output, memory revision read, exported records, records omitted by
 * {@code --narrow-scope}, records omitted because they are {@code INVALIDATED}, exported records whose
 * redistribution right is not {@code PERMITTED}, and the bundle digest.
 */
public record ExportResult(Path output, long revision, long exported, long excludedByScope, long invalidated,
        long notRedistributable, String sha256) {
}
