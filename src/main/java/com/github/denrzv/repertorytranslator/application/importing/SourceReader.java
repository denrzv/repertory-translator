package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.nio.file.Path;

/** Reads one source format. Implementations live in {@code adapter.in.source}. */
public interface SourceReader {

    /** The adapter ID used on the command line and in snapshot references. */
    String adapterId();

    /** The adapter version; a contract change bumps it, so the same file becomes a new snapshot. */
    int adapterVersion();

    /**
     * Checks, without reading content, that the input is a stable snapshot (for SQLite: no sidecar files).
     * The service decides when it runs.
     *
     * @throws InputRejected when the input is not a stable snapshot
     */
    void checkSourceStable(Path input);

    /**
     * Reads the records of {@code dataset} into {@code sink} and describes the source.
     *
     * @throws InputRejected on any hard error; the message never contains label text
     */
    SourceDescription read(Path input, DatasetId dataset, TemporaryFiles temporaryFiles, SourceSink sink);
}
