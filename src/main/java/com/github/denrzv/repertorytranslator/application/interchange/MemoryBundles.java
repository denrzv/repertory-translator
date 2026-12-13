package com.github.denrzv.repertorytranslator.application.interchange;

import java.nio.file.Path;
import java.util.function.Consumer;

/** Writes and strictly reads memory bundles (design D7). */
public interface MemoryBundles {

    /** The bundle format name. */
    String FORMAT = "repertory-memory-bundle";

    /** The bundle format version. */
    int FORMAT_VERSION = 1;

    /** A repeatable source of records in ascending evidence ID order. */
    @FunctionalInterface
    interface RecordSource {
        void forEach(Consumer<BundleRecord> consumer);
    }

    /**
     * Writes {@code count} records to a new temporary file beside {@code output} and publishes it with an
     * operation that fails when the destination exists, then removes the temporary name. Any failure removes the
     * temporary file. {@code beforePublish} runs after the file is complete and forced to disk.
     *
     * @return the SHA-256 of the published file
     * @throws com.github.denrzv.repertorytranslator.application.importing.InputRejected when the output appeared
     *         meanwhile or cannot be published
     */
    String write(Path output, long count, RecordSource records, Runnable beforePublish);

    /**
     * Validates a whole bundle (framing, digest and counts first, then every line) and passes each record in
     * order to {@code consumer}. Nothing is passed when the framing is invalid.
     *
     * @return the number of records
     * @throws com.github.denrzv.repertorytranslator.application.importing.InputRejected when the bundle is invalid
     */
    long read(Path bundle, Consumer<BundleRecord> consumer);
}
