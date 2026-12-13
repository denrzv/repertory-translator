package com.github.denrzv.repertorytranslator.application.interchange;

/**
 * The import summary: the published revision (or the unchanged latest one), whether a revision was published,
 * the bundle digest, records read, added, already present, present with a differing decision history, omitted
 * by {@code --narrow-scope}, and added or present records whose snapshot is not published locally.
 */
public record ImportMemoryResult(long revision, boolean published, String bundleSha256, long records, long added,
        long present, long differingHistory, long excludedByScope, long unverifiedProvenance) {
}
