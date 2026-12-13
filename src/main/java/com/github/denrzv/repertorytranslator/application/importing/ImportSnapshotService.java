package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.graph.Anomaly;
import com.github.denrzv.repertorytranslator.domain.source.graph.GraphValidator;
import com.github.denrzv.repertorytranslator.domain.source.graph.SourceRejectedException;
import com.github.denrzv.repertorytranslator.domain.source.graph.ValidationResult;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Imports one source file as an immutable snapshot (design D3): check paths, lock, recover, check stability
 * and fingerprint, stage in batches, validate and derive, compute the content digest, stage the invalidation of
 * stored memory evidence that disagrees with the snapshot (translation-memory design D12), re-check the source and
 * publish the snapshot with that reconciliation in one transaction. Any hard error before publication removes the
 * staged rows before it is reported; after publication nothing is removed. The input is resolved once to its real
 * path, which every later step uses.
 */
public final class ImportSnapshotService {

    static final String SOURCE_CHANGED = "the source changed during import";

    private final SourceReaders readers;
    private final WorkspaceGuard guard;
    private final SnapshotStoreFactory stores;
    private final InputFingerprinter fingerprinter;
    private final WorkspaceMutation mutation;

    public ImportSnapshotService(SourceReaders readers, WorkspaceGuard guard, SnapshotStoreFactory stores,
            InputFingerprinter fingerprinter) {
        this.readers = readers;
        this.guard = guard;
        this.stores = stores;
        this.fingerprinter = fingerprinter;
        this.mutation = new WorkspaceMutation(guard);
    }

    public ImportResult importSnapshot(ImportRequest request) {
        DatasetId dataset = datasetId(request.datasetId());
        Registration registration = new Registration(request.edition(), request.licenseEvidence(),
                rights(request.rights()));
        SourceReader reader = readers.get(request.adapterId());
        Path[] source = new Path[1];
        Runnable underLock = () -> {
            source[0] = realSource(request.input());
            guard.checkPaths(source[0], request.workspace());
        };
        return mutation.run(new WorkspaceMutation.Target(request.workspace(), request.input(),
                        WorkspaceMutation.Creation.CREATE, underLock),
                stores::openForImport, SnapshotStore::removeAbandonedStaging,
                (store, lock) -> new Run(request, source[0], dataset, registration, reader, store, lock).execute());
    }

    /** One import run while the lock is held. */
    private final class Run {

        private final ImportRequest request;
        private final Path source;
        private final DatasetId dataset;
        private final Registration registration;
        private final SourceReader reader;
        private final SnapshotStore store;
        private final TrackingTemporaryFiles temporaryFiles;
        private Optional<MemoryReconciliation> reconciliation = Optional.empty();

        Run(ImportRequest request, Path source, DatasetId dataset, Registration registration, SourceReader reader,
                SnapshotStore store, WorkspaceLock lock) {
            this.request = request;
            this.source = source;
            this.dataset = dataset;
            this.registration = registration;
            this.reader = reader;
            this.store = store;
            this.temporaryFiles = new TrackingTemporaryFiles(lock.temporaryFiles());
        }

        ImportResult execute() {
            Path input = source;
            Fingerprint fingerprint = stableFingerprint(input);
            SnapshotRef ref = new SnapshotRef(dataset, reader.adapterId(), reader.adapterVersion(),
                    fingerprint.sha256());
            Optional<SnapshotInfo> existing = store.findPublished(ref);
            if (existing.isPresent()) {
                if (!existing.get().registration().equals(registration)) {
                    throw new InvalidRequest("registered metadata cannot be changed by re-import (snapshot " + ref
                            + ")");
                }
                recheckSource(input, fingerprint);
                return new ImportResult(ImportResult.Status.ALREADY_REGISTERED, existing.get());
            }
            String fileName = request.input().getFileName().toString();
            long snapshotId = store.createStaging(ref, new SnapshotInfo.Input(fingerprint.sha256(), fingerprint.size(),
                    fileName), registration);
            stageAndPublishOrDiscard(snapshotId, ref, input, fingerprint);
            // Past this point the snapshot is published: a failure is reported but never cleans anything up.
            return new ImportResult(ImportResult.Status.IMPORTED, store.findPublished(ref).orElseThrow(
                    () -> new IllegalStateException("the published snapshot " + ref + " cannot be read back")),
                    reconciliation.orElse(null));
        }

        /**
         * Pre-publication phase: any failure up to and including the publish transaction discards the staging
         * snapshot. Discarding never touches a snapshot whose status is already {@code PUBLISHED}.
         */
        private void stageAndPublishOrDiscard(long snapshotId, SnapshotRef ref, Path input, Fingerprint fingerprint) {
            try {
                stageValidateAndPublish(snapshotId, ref, input, fingerprint);
            } catch (SourceRejectedException e) {
                discard(snapshotId, e);
                throw new InputRejected(e.getMessage(), e);
            } catch (RuntimeException | Error e) {
                discard(snapshotId, e);
                throw e;
            } finally {
                temporaryFiles.deleteAll();
            }
        }

        private void stageValidateAndPublish(long snapshotId, SnapshotRef ref, Path input, Fingerprint fingerprint) {
            StagingWriter writer = store.writer(snapshotId);
            StagingSink sink = new StagingSink(writer);
            SourceDescription description = reader.read(input, dataset, temporaryFiles, sink);
            if (!description.consumedSha256().equals(fingerprint.sha256())) {
                throw new InputRejected(SOURCE_CHANGED);
            }
            ValidationResult validation = new GraphValidator().validate(sink.index(),
                    description.foreignNativeIds(), description.structureKind());
            for (int i = 0; i < validation.size(); i++) {
                writer.path(validation.pathAt(i));
            }
            List<Anomaly> anomalies = new ArrayList<>(validation.anomalies());
            anomalies.addAll(sink.linkAnomalies());
            for (int i = 0; i < anomalies.size(); i++) {
                writer.anomaly(i + 1, anomalies.get(i));
            }
            writer.flush();
            String contentDigest = store.contentDigest(snapshotId, ContentHeader.of(ref, description));
            reconciliation = store.stageEvidenceReconciliation(snapshotId, ref, description.sourceLanguage(),
                    registration.rights());
            recheckSource(input, fingerprint);
            SnapshotCounts counts = new SnapshotCounts(validation.size(), sink.chapters(), sink.links(),
                    sink.references(), description.otherDatasetRecords(),
                    new SnapshotCounts.Quarantined(validation.quarantinedRows(), sink.quarantinedLinks()),
                    countByType(anomalies));
            store.publish(snapshotId, description, contentDigest, counts, reconciliation);
        }

        /** D3 step 4: stability check, fingerprint, stability check. */
        private Fingerprint stableFingerprint(Path input) {
            reader.checkSourceStable(input);
            Fingerprint fingerprint = fingerprinter.fingerprint(input);
            reader.checkSourceStable(input);
            return fingerprint;
        }

        /**
         * D3 step 8, also used before reporting an already registered snapshot. The supplied path must still
         * resolve to the same real file: a symbolic link retargeted during the import is a changed source.
         */
        private void recheckSource(Path input, Fingerprint first) {
            Path now;
            try {
                now = request.input().toRealPath();
            } catch (IOException e) {
                throw new InputRejected(SOURCE_CHANGED, e);
            }
            if (!now.equals(input)) {
                throw new InputRejected(SOURCE_CHANGED);
            }
            Fingerprint second = fingerprinter.fingerprint(input);
            if (!second.equals(first)) {
                throw new InputRejected(SOURCE_CHANGED);
            }
            reader.checkSourceStable(input);
        }

        private void discard(long snapshotId, Throwable failure) {
            try {
                store.discard(snapshotId);
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            reconciliation.ifPresent(r -> {
                try {
                    store.discardMemoryRevision(r.revision());
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            });
        }
    }

    /**
     * Resolves the supplied input once to its real path. Fingerprinting, reading and the stability checks all
     * use that path, so sidecar files are looked for beside the actual file, not beside a symbolic link.
     */
    private static Path realSource(Path supplied) {
        try {
            return supplied.toRealPath();
        } catch (IOException e) {
            throw new InputRejected("the input file cannot be resolved", e);
        }
    }

    private static Map<String, Long> countByType(List<Anomaly> anomalies) {
        Map<String, Long> counts = new HashMap<>();
        anomalies.forEach(a -> counts.merge(a.type().name(), 1L, Long::sum));
        return counts;
    }

    private static DatasetId datasetId(String value) {
        try {
            return new DatasetId(value);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest(e.getMessage(), e);
        }
    }

    private static Rights rights(List<String> options) {
        try {
            return Rights.parse(options);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest(e.getMessage(), e);
        }
    }

    /** Remembers the temporary files of this run so they are deleted when it ends. */
    private static final class TrackingTemporaryFiles implements TemporaryFiles {

        private final TemporaryFiles delegate;
        private final List<Path> created = new ArrayList<>();

        TrackingTemporaryFiles(TemporaryFiles delegate) {
            this.delegate = delegate;
        }

        @Override
        public Path create() {
            Path file = delegate.create();
            created.add(file);
            return file;
        }

        @Override
        public void delete(Path file) {
            delegate.delete(file);
            created.remove(file);
        }

        void deleteAll() {
            new ArrayList<>(created).forEach(this::delete);
        }
    }
}
