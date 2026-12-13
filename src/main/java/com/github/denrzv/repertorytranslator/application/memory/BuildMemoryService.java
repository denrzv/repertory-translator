package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.coverage.SnapshotSelection;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceRule;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.domain.memory.InvalidationReason;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Records supplied labels of one published snapshot as evidence (design D4). New IDs add evidence, keys and an
 * assessment under the rule. Existing IDs are first verified against the row (design D12): an invalidated entry is
 * skipped, a disagreeing one is invalidated in this revision, and only an agreeing one gains an assessment when the
 * rule version has none; an existing assessment must be identical. The staging revision is created on the first write, so a build that
 * adds nothing appends no revision and consumes no revision ID.
 */
public final class BuildMemoryService {

    /** The target language of supplied labels. */
    public static final String TARGET_LANGUAGE = "ru";
    private static final int CHUNK = 1_000;

    private final WorkspaceMutation mutation;
    private final MemoryStorage storage;
    private final EvidenceRule rule;

    public BuildMemoryService(WorkspaceMutation mutation, MemoryStorage storage, EvidenceRule rule) {
        this.mutation = mutation;
        this.storage = storage;
        this.rule = rule;
    }

    public BuildResult build(BuildRequest request) {
        DatasetId dataset = SnapshotSelection.dataset(request.datasetId());
        return mutation.run(WorkspaceMutation.Target.existing(request.workspace()), storage::openForWrite,
                MemoryStore::recoverAbandonedWork, (store, lock) -> {
                    SnapshotInfo snapshot = SnapshotSelection.select(dataset, request.snapshot(),
                            store.publishedSnapshots(dataset));
                    return new Run(store, snapshot, request.allScopes()).execute();
                });
    }

    /** One build while the lock is held. */
    private final class Run {

        private final MemoryStore store;
        private final SnapshotInfo snapshot;
        private final boolean allScopes;
        private final List<Candidate> chunk = new ArrayList<>(CHUNK);
        private final Map<EvidenceFlag, Long> flagged = new EnumMap<>(EvidenceFlag.class);
        private final Map<UpstreamClass, Long> byClass = new EnumMap<>(UpstreamClass.class);
        private MemoryWriter writer;
        private long revision;
        private long added;
        private long present;
        private long reassessed;
        private long skipped;
        private long invalidated;

        Run(MemoryStore store, SnapshotInfo snapshot, boolean allScopes) {
            this.store = store;
            this.snapshot = snapshot;
            this.allScopes = allScopes;
        }

        BuildResult execute() {
            try {
                store.forEachSourceRow(snapshot.ref(), this::accept);
                flushChunk();
                if (writer != null) {
                    writer.flush();
                    store.publish(revision, summary());
                }
            } catch (RuntimeException | Error e) {
                discardQuietly(e);
                throw e;
            }
            boolean published = writer != null;
            long reported = published ? revision : store.latestPublishedRevision();
            return new BuildResult(snapshot.ref(), reported, published, WorkingScope.name(allScopes),
                    rule.version(), new BuildResult.Counts(added, present, reassessed, skipped, invalidated, flagged,
                    byClass));
        }

        /** Creates the staging revision on the first write, so a build that adds nothing consumes no revision ID. */
        private MemoryWriter writer() {
            if (writer == null) {
                revision = store.createStagingRevision(RevisionKind.BUILD);
                writer = store.writer(revision);
            }
            return writer;
        }

        private void accept(SourceRow row) {
            if (!WorkingScope.includes(row.scope(), allScopes)) {
                return;
            }
            if (Text.isBlank(row.suppliedLabel())) {
                skipped++;
                return;
            }
            Evidence evidence = evidenceOf(snapshot, row);
            Set<EvidenceFlag> flags = rule.assess(row.sourceText(), row.suppliedLabel(), row.quarantined());
            flags.forEach(f -> flagged.merge(f, 1L, Long::sum));
            byClass.merge(evidence.upstreamClass(), 1L, Long::sum);
            chunk.add(new Candidate(evidence, flags, row));
            if (chunk.size() >= CHUNK) {
                flushChunk();
            }
        }

        private void flushChunk() {
            if (chunk.isEmpty()) {
                return;
            }
            List<String> ids = chunk.stream().map(c -> c.evidence().evidenceId()).toList();
            Set<String> existing = store.existingIds(ids);
            Map<String, StoredEvidence> stored = new java.util.HashMap<>();
            store.evidenceByIds(existing, store.latestPublishedRevision()).forEach(e -> stored.put(e.id(), e));
            Map<String, StoredEvidence.Assessment> assessed = store.assessments(existing, rule.version());
            for (Candidate candidate : chunk) {
                String id = candidate.evidence().evidenceId();
                StoredEvidence.Assessment assessment = new StoredEvidence.Assessment(rule.version(), 0, 0,
                        candidate.flags());
                if (!existing.contains(id)) {
                    writer().evidence(candidate.evidence(), candidate.evidence().keys(), null);
                    writer().assessment(id, assessment);
                    added++;
                    continue;
                }
                present++;
                if (!verified(stored.get(id), candidate.row())) {
                    continue;
                }
                StoredEvidence.Assessment previous = assessed.get(id);
                if (previous == null) {
                    writer().assessment(id, assessment);
                    reassessed++;
                } else if (!previous.flags().equals(assessment.flags())) {
                    throw new IllegalStateException("evidence " + id + " already has a different assessment under "
                            + rule.version());
                }
            }
            chunk.clear();
        }

        /**
         * Verifies an existing entry against its row (design D12). Returns false for an entry already invalidated
         * or invalidated now, which then gains no assessment.
         */
        private boolean verified(StoredEvidence existing, SourceRow row) {
            if (existing.invalidation() != null) {
                return false;
            }
            Optional<InvalidationReason> reason = EvidenceReconciliation.compare(existing,
                    EvidenceReconciliation.LocalSnapshot.of(snapshot), row);
            if (reason.isEmpty()) {
                return true;
            }
            writer().invalidation(existing.id(), snapshot.ref().toString(), reason.get());
            invalidated++;
            return false;
        }

        private Map<String, Long> summary() {
            Map<String, Long> summary = new LinkedHashMap<>();
            summary.put("added", added);
            summary.put("present", present);
            summary.put("reassessed", reassessed);
            summary.put("skipped", skipped);
            summary.put("invalidated", invalidated);
            return summary;
        }

        private void discardQuietly(Throwable failure) {
            if (writer == null) {
                return;
            }
            try {
                store.discard(revision);
            } catch (RuntimeException e) {
                failure.addSuppressed(e);
            }
        }
    }

    /**
     * The evidence a supplied label of {@code row} gives: the single mapping from a published row to evidence,
     * also used by bundle import to reconcile records with a local snapshot.
     */
    public static Evidence evidenceOf(SnapshotInfo snapshot, SourceRow row) {
        return evidenceOf(snapshot.ref(), snapshot.source().sourceLanguage(), snapshot.registration().rights(), row);
    }

    /** The evidence a supplied label of {@code row} gives in a snapshot with these values, staging or published. */
    public static Evidence evidenceOf(SnapshotRef ref, String sourceLanguage, Rights rights, SourceRow row) {
        return Evidence.supplied(
                new Evidence.Location(ref.dataset(), ref.toString(), row.rowKey(), row.nativeId(), row.scope()),
                new Evidence.Content(sourceLanguage, TARGET_LANGUAGE, row.kind(), row.sourceText(),
                        row.kind() == PathKind.RESOLVED ? row.ancestors() : List.of(), row.suppliedLabel()),
                row.suppliedTag(), rights);
    }

    private record Candidate(Evidence evidence, Set<EvidenceFlag> flags, SourceRow row) {
    }
}
