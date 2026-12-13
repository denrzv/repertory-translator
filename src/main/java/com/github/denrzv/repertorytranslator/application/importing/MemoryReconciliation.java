package com.github.denrzv.repertorytranslator.application.importing;

/**
 * A staging memory revision of kind {@code IMPORT} that invalidates stored evidence disagreeing with a snapshot
 * being registered (translation-memory design D12). It is published in the snapshot's publishing transaction.
 */
public record MemoryReconciliation(long revision, long invalidated) {
}
