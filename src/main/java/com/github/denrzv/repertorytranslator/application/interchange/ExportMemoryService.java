package com.github.denrzv.repertorytranslator.application.interchange;

import com.github.denrzv.repertorytranslator.application.coverage.SnapshotSelection;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStorage;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceStatus;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Exports the memory of one published revision as a bundle (design D7). Read-only on the workspace; it creates
 * only its output file and one temporary file beside it, never replaces a file and never broadens a scope.
 */
public final class ExportMemoryService {

    private final MemoryStorage storage;
    private final MemoryBundles bundles;
    private final Runnable beforePublish;

    public ExportMemoryService(MemoryStorage storage, MemoryBundles bundles) {
        this(storage, bundles, () -> { });
    }

    /** With a hook that runs before publication, for tests of a destination created meanwhile. */
    ExportMemoryService(MemoryStorage storage, MemoryBundles bundles, Runnable beforePublish) {
        this.storage = storage;
        this.bundles = bundles;
        this.beforePublish = beforePublish;
    }

    public ExportResult export(ExportRequest request) {
        Set<DatasetId> sources = request.sourceDatasets().stream().map(SnapshotSelection::dataset)
                .collect(Collectors.toSet());
        NarrowScope narrow = NarrowScope.parse(request.narrowScope());
        Path output = checkOutput(request.output(), request.workspace());
        try (MemoryQueries queries = storage.openForMemoryRead(request.workspace())) {
            long revision = queries.latestPublishedRevision();
            Selection counted = new Selection(queries, revision, sources, narrow);
            counted.forEach(r -> { });
            String sha256 = bundles.write(output, counted.exported,
                    new Selection(queries, revision, sources, narrow), beforePublish);
            return new ExportResult(output, revision, counted.exported, counted.excluded, counted.invalidated,
                    counted.notRedistributable, sha256);
        }
    }

    /** The records of a revision after source and scope selection, with counts of one pass. */
    private static final class Selection implements MemoryBundles.RecordSource {

        private final MemoryQueries queries;
        private final long revision;
        private final Set<DatasetId> sources;
        private final NarrowScope narrow;
        private long exported;
        private long excluded;
        private long invalidated;
        private long notRedistributable;

        Selection(MemoryQueries queries, long revision, Set<DatasetId> sources, NarrowScope narrow) {
            this.queries = queries;
            this.revision = revision;
            this.sources = sources;
            this.narrow = narrow;
        }

        @Override
        public void forEach(Consumer<BundleRecord> consumer) {
            exported = 0;
            excluded = 0;
            invalidated = 0;
            notRedistributable = 0;
            queries.forEachEvidence(revision, stored -> {
                Evidence evidence = stored.evidence();
                if (!sources.isEmpty() && !sources.contains(evidence.location().dataset())) {
                    return;
                }
                if (stored.status() == EvidenceStatus.INVALIDATED) {
                    invalidated++;
                    return;
                }
                narrow.apply(evidence.reuseScope()).ifPresentOrElse(scope -> {
                    exported++;
                    if (evidence.rights().redistribution() != RightsDecision.PERMITTED) {
                        notRedistributable++;
                    }
                    consumer.accept(BundleRecord.of(stored).withEvidence(new Evidence(evidence.evidenceId(),
                            evidence.origin(), evidence.location(), evidence.content(), evidence.upstreamTag(),
                            scope, evidence.rights())));
                }, () -> excluded++);
            });
        }
    }

    /** Refuses an existing output, a missing directory and any output inside the workspace, with exit code 2. */
    private static Path checkOutput(Path output, Path workspace) {
        Path absolute = output.toAbsolutePath().normalize();
        if (Files.exists(absolute, LinkOption.NOFOLLOW_LINKS)) {
            throw new InvalidRequest("the output exists: " + output);
        }
        Path parent = absolute.getParent();
        Path realParent;
        try {
            realParent = parent.toRealPath();
        } catch (IOException e) {
            throw new InvalidRequest("the output directory does not exist: " + parent);
        }
        Path realWorkspace;
        try {
            realWorkspace = workspace.toRealPath();
        } catch (IOException e) {
            realWorkspace = workspace.toAbsolutePath().normalize();
        }
        if (realParent.startsWith(realWorkspace)) {
            throw new InvalidRequest("the output lies inside the workspace: " + output);
        }
        return realParent.resolve(absolute.getFileName());
    }
}
