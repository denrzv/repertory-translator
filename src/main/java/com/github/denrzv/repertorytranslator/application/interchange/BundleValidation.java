package com.github.denrzv.repertorytranslator.application.interchange;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.memory.EvidenceReconciliation;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStore;
import com.github.denrzv.repertorytranslator.application.memory.SourceRow;
import com.github.denrzv.repertorytranslator.application.memory.StoredEvidence;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import com.github.denrzv.repertorytranslator.domain.memory.InvalidationReason;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseScope;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Validates every record of a private bundle copy before any write (design D7): the mandatory {@code tm-evidence-v1}
 * assessment and its deterministic flags, rights–scope consistency, reconciliation with locally published snapshots
 * (provenance, rights, context and the whole assessment, design D12), and comparison with existing entries. It
 * decides which records are added and counts the others.
 */
final class BundleValidation {

    private static final int CHUNK = 500;
    private static final String DISAGREES = " disagrees with the local snapshot";
    private static final String EVIDENCE = "evidence ";
    private static final EvidenceFlagger RULE = new EvidenceFlagger();

    private final MemoryStore store;
    private final MemoryBundles bundles;
    private final NarrowScope narrow;
    private final Map<String, Optional<SnapshotInfo>> snapshots = new HashMap<>();
    private final Map<String, Map<String, SourceRow>> localRows = new HashMap<>();
    private final Set<String> toAdd = new HashSet<>();
    private final List<BundleRecord> chunk = new ArrayList<>();
    private long revision;
    private long records;
    private long present;
    private long differingHistory;
    private long excludedByScope;
    private long unverified;

    BundleValidation(MemoryStore store, MemoryBundles bundles, NarrowScope narrow) {
        this.store = store;
        this.bundles = bundles;
        this.narrow = narrow;
    }

    void validate(Path copy) {
        Map<String, Set<String>> needed = new HashMap<>();
        records = bundles.read(copy, rec -> {
            checkAssessment(rec);
            checkRightsAndScope(rec.evidence());
            needed.computeIfAbsent(rec.evidence().location().snapshotRef(), k -> new HashSet<>())
                    .add(rec.evidence().location().rowKey());
        });
        needed.forEach(this::loadLocalRows);
        revision = store.latestPublishedRevision();
        bundles.read(copy, rec -> {
            boolean local = reconcile(rec);
            Optional<ReuseScope> scope = narrow.apply(rec.evidence().reuseScope());
            if (scope.isEmpty()) {
                excludedByScope++;
                return;
            }
            if (!local) {
                unverified++;
            }
            chunk.add(withScope(rec, scope.get()));
            if (chunk.size() >= CHUNK) {
                compareChunk();
            }
        });
        compareChunk();
    }

    Set<String> toAdd() {
        return toAdd;
    }

    long records() {
        return records;
    }

    long present() {
        return present;
    }

    long differingHistory() {
        return differingHistory;
    }

    long excludedByScope() {
        return excludedByScope;
    }

    long unverified() {
        return unverified;
    }

    static BundleRecord withScope(BundleRecord rec, ReuseScope scope) {
        Evidence e = rec.evidence();
        return rec.withEvidence(new Evidence(e.evidenceId(), e.origin(), e.location(), e.content(), e.upstreamTag(),
                scope, e.rights()));
    }

    /**
     * The record must carry its {@code tm-evidence-v1} assessment, whose flags other than {@code QUARANTINED_SOURCE}
     * are those the rule computes from the record's own texts. {@code QUARANTINED_SOURCE} is checked against the
     * local row in {@link #reconcile}, or taken as supplied when the snapshot is absent.
     */
    private static void checkAssessment(BundleRecord rec) {
        Evidence evidence = rec.evidence();
        Set<EvidenceFlag> bundled = assessed(rec);
        if (bundled == null) {
            throw new InputRejected(EVIDENCE + evidence.evidenceId() + " has no " + EvidenceFlagger.VERSION
                    + " assessment");
        }
        Set<EvidenceFlag> computed = RULE.assess(evidence.content().sourceText(), evidence.content().targetText(),
                bundled.contains(EvidenceFlag.QUARANTINED_SOURCE));
        if (!computed.equals(bundled)) {
            throw new InputRejected(EVIDENCE + evidence.evidenceId() + " has " + EvidenceFlagger.VERSION
                    + " flags that do not match its texts");
        }
    }

    /** The flags of the record's {@code tm-evidence-v1} assessment, or null without one. */
    private static Set<EvidenceFlag> assessed(BundleRecord rec) {
        return rec.assessments().stream().filter(a -> EvidenceFlagger.VERSION.equals(a.rule())).findFirst()
                .map(a -> a.flags().isEmpty() ? Set.<EvidenceFlag>of() : Set.copyOf(EnumSet.copyOf(a.flags())))
                .orElse(null);
    }

    private static void checkRightsAndScope(Evidence evidence) {
        if (!evidence.reuseScope().allowedBy(evidence.location().dataset(), evidence.rights().crossDatasetReuse())) {
            throw new InputRejected(EVIDENCE + evidence.evidenceId() + " has the reuse scope "
                    + evidence.reuseScope() + ", which its own rights do not allow");
        }
    }

    private void loadLocalRows(String snapshotRef, Set<String> rowKeys) {
        SnapshotRef ref = SnapshotRef.parse(snapshotRef);
        Optional<SnapshotInfo> snapshot = store.publishedSnapshot(ref);
        snapshots.put(snapshotRef, snapshot);
        if (snapshot.isEmpty()) {
            return;
        }
        Map<String, SourceRow> rows = new HashMap<>();
        store.forEachSourceRow(ref, row -> {
            if (rowKeys.contains(row.rowKey())) {
                rows.put(row.rowKey(), row);
            }
        });
        localRows.put(snapshotRef, rows);
    }

    /** Returns true when the record's snapshot is published locally, after checking that they agree. */
    private boolean reconcile(BundleRecord rec) {
        Evidence bundled = rec.evidence();
        Optional<SnapshotInfo> snapshot = snapshots.get(bundled.location().snapshotRef());
        if (snapshot.isEmpty()) {
            return false;
        }
        SourceRow row = localRows.get(bundled.location().snapshotRef()).get(bundled.location().rowKey());
        Optional<InvalidationReason> disagreement = EvidenceReconciliation.compare(bundled, assessed(rec),
                EvidenceReconciliation.LocalSnapshot.of(snapshot.get()), row);
        if (disagreement.isPresent()) {
            throw new InputRejected(EVIDENCE + bundled.evidenceId() + DISAGREES + " ("
                    + disagreement.get() + ")");
        }
        return true;
    }

    private void compareChunk() {
        if (chunk.isEmpty()) {
            return;
        }
        Set<String> existing = store.existingIds(chunk.stream().map(r -> r.evidence().evidenceId()).toList());
        for (BundleRecord rec : chunk) {
            String id = rec.evidence().evidenceId();
            if (!existing.contains(id)) {
                toAdd.add(id);
                continue;
            }
            StoredEvidence stored = store.evidence(id, revision).orElseThrow(
                    () -> new IllegalStateException("existing evidence " + id + " cannot be read"));
            compare(rec, stored);
            present++;
        }
        chunk.clear();
    }

    private void compare(BundleRecord rec, StoredEvidence stored) {
        Evidence local = stored.evidence();
        Evidence bundled = rec.evidence();
        boolean same = local.origin() == bundled.origin() && local.location().equals(bundled.location())
                && local.content().equals(bundled.content())
                && Objects.equals(local.upstreamTag(), bundled.upstreamTag())
                && local.rights().equals(bundled.rights());
        if (!same) {
            throw new InputRejected(EVIDENCE + bundled.evidenceId() + " exists with different content");
        }
        for (BundleRecord.Assessment assessment : rec.assessments()) {
            stored.assessments().stream().filter(a -> a.rule().equals(assessment.rule())).findFirst()
                    .filter(a -> !a.flags().equals(assessment.flags())).ifPresent(a -> {
                        throw new InputRejected(EVIDENCE + bundled.evidenceId() + " has a different "
                                + assessment.rule() + " assessment");
                    });
        }
        if (!BundleRecord.of(stored).decisions().equals(rec.decisions())) {
            differingHistory++;
        }
    }
}
