package com.github.denrzv.repertorytranslator.application.interchange;

import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.importing.Fingerprint;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.TemporaryFiles;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceGuard;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStorage;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStore;
import com.github.denrzv.repertorytranslator.application.memory.MemoryWriter;
import com.github.denrzv.repertorytranslator.application.memory.RevisionKind;
import com.github.denrzv.repertorytranslator.application.memory.StoredEvidence;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Imports a memory bundle (design D7, D10): path checks, lock, workspace creation or migration, recovery, a
 * private copy taken while hashing, full validation of the copy before any write, staged batches, a re-check of
 * the original and one publishing transaction. Existing entries keep their stored scope, status and decisions.
 */
public final class ImportMemoryService {

    static final String INPUT_CHANGED = "the input changed during import";

    private final WorkspaceMutation mutation;
    private final WorkspaceGuard guard;
    private final MemoryStorage storage;
    private final MemoryBundles bundles;
    private final InputFingerprinter fingerprinter;
    private final Runnable afterValidation;

    public ImportMemoryService(WorkspaceMutation mutation, WorkspaceGuard guard, MemoryStorage storage,
            MemoryBundles bundles, InputFingerprinter fingerprinter) {
        this(mutation, guard, storage, bundles, fingerprinter, () -> { });
    }

    /** With a hook that runs after validation and before staging, for tests of a bundle changed meanwhile. */
    ImportMemoryService(WorkspaceMutation mutation, WorkspaceGuard guard, MemoryStorage storage,
            MemoryBundles bundles, InputFingerprinter fingerprinter, Runnable afterValidation) {
        this.mutation = mutation;
        this.guard = guard;
        this.storage = storage;
        this.bundles = bundles;
        this.fingerprinter = fingerprinter;
        this.afterValidation = afterValidation;
    }

    public ImportMemoryResult importBundle(ImportMemoryRequest request) {
        NarrowScope narrow = NarrowScope.parse(request.narrowScope());
        Path[] source = new Path[1];
        Runnable underLock = () -> {
            source[0] = realPath(request.input());
            guard.checkPaths(source[0], request.workspace());
        };
        return mutation.run(new WorkspaceMutation.Target(request.workspace(), request.input(),
                        WorkspaceMutation.Creation.CREATE, underLock),
                storage::openForWrite, MemoryStore::recoverAbandonedWork,
                (store, lock) -> new Run(request.input(), source[0], narrow, store, lock.temporaryFiles())
                        .execute());
    }

    /** One import while the lock is held. */
    private final class Run {

        private final Path supplied;
        private final Path source;
        private final NarrowScope narrow;
        private final MemoryStore store;
        private final TemporaryFiles temporaryFiles;

        Run(Path supplied, Path source, NarrowScope narrow, MemoryStore store, TemporaryFiles temporaryFiles) {
            this.supplied = supplied;
            this.source = source;
            this.narrow = narrow;
            this.store = store;
            this.temporaryFiles = temporaryFiles;
        }

        ImportMemoryResult execute() {
            Fingerprint first = fingerprinter.fingerprint(source);
            Path copy = temporaryFiles.create();
            try {
                if (!copyHashing(source, copy).equals(first.sha256())) {
                    throw new InputRejected(INPUT_CHANGED);
                }
                BundleValidation validation = new BundleValidation(store, bundles, narrow);
                validation.validate(copy);
                afterValidation.run();
                if (validation.toAdd().isEmpty()) {
                    recheck(first);
                    return result(store.latestPublishedRevision(), false, first, validation);
                }
                long revision = stageAndPublish(copy, validation, first);
                return result(revision, true, first, validation);
            } finally {
                temporaryFiles.delete(copy);
            }
        }

        private long stageAndPublish(Path copy, BundleValidation validation, Fingerprint first) {
            long revision = store.createStagingRevision(RevisionKind.IMPORT);
            try {
                MemoryWriter writer = store.writer(revision);
                Set<String> toAdd = validation.toAdd();
                bundles.read(copy, rec -> narrow.apply(rec.evidence().reuseScope()).ifPresent(scope -> {
                    if (toAdd.contains(rec.evidence().evidenceId())) {
                        write(writer, revision, BundleValidation.withScope(rec, scope), first.sha256());
                    }
                }));
                writer.flush();
                recheck(first);
                store.publish(revision, summary(validation));
                return revision;
            } catch (RuntimeException | Error e) {
                try {
                    store.discard(revision);
                } catch (RuntimeException cleanupFailure) {
                    e.addSuppressed(cleanupFailure);
                }
                throw e;
            }
        }

        private static void write(MemoryWriter writer, long revision, BundleRecord rec, String bundleSha256) {
            String id = rec.evidence().evidenceId();
            writer.evidence(rec.evidence(), rec.evidence().keys(), bundleSha256);
            rec.assessments().forEach(a -> writer.assessment(id,
                    new StoredEvidence.Assessment(a.rule(), 0, revision, a.flags())));
            rec.decisions().forEach(d -> writer.decision(id,
                    new StoredEvidence.Decision(0, d.kind(), d.reason(), d.decidedAt(), revision, "BUNDLE")));
        }

        /** The supplied path must still resolve to the same file with the same fingerprint. */
        private void recheck(Fingerprint first) {
            if (!realPath(supplied).equals(source) || !fingerprinter.fingerprint(source).equals(first)) {
                throw new InputRejected(INPUT_CHANGED);
            }
        }

        private ImportMemoryResult result(long revision, boolean published, Fingerprint first,
                BundleValidation v) {
            return new ImportMemoryResult(revision, published, first.sha256(), v.records(), v.toAdd().size(),
                    v.present(), v.differingHistory(), v.excludedByScope(), v.unverified());
        }

        private Map<String, Long> summary(BundleValidation v) {
            Map<String, Long> summary = new LinkedHashMap<>();
            summary.put("records", v.records());
            summary.put("added", (long) v.toAdd().size());
            summary.put("present", v.present());
            summary.put("differingHistory", v.differingHistory());
            summary.put("excludedByScope", v.excludedByScope());
            summary.put("unverifiedProvenance", v.unverified());
            return summary;
        }
    }

    /** Copies the bundle into the managed private copy and returns the SHA-256 of the copied bytes. */
    private static String copyHashing(Path source, Path copy) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new DigestInputStream(Files.newInputStream(source), digest)) {
                Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException e) {
            throw new InputRejected("the input file cannot be read", e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static Path realPath(Path supplied) {
        try {
            return supplied.toRealPath();
        } catch (IOException e) {
            throw new InputRejected("the input file cannot be resolved", e);
        }
    }
}
