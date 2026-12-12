package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceStatus;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Records manual evidence decisions (design D3) and reports affected rows (design D5). A preview opens the
 * workspace read-only and writes nothing; a decision appends one row with a new published revision.
 */
public final class EvidenceDecisionService {

    private final WorkspaceMutation mutation;
    private final MemoryStorage storage;

    public EvidenceDecisionService(WorkspaceMutation mutation, MemoryStorage storage) {
        this.mutation = mutation;
        this.storage = storage;
    }

    /** {@code repertory memory evidence reject|flag|clear}. */
    public record Request(DecisionKind kind, String evidenceId, String reason, boolean preview, Path workspace) {
    }

    public DecisionResult decide(Request request) {
        if (Text.isBlank(request.reason())) {
            throw new InvalidRequest("give a non-blank --reason");
        }
        if (request.preview()) {
            try (MemoryQueries queries = storage.openForMemoryRead(request.workspace())) {
                long revision = queries.latestPublishedRevision();
                StoredEvidence evidence = find(queries, request.evidenceId(), revision);
                EvidenceStatus after = hypothetical(evidence, request.kind());
                return new DecisionResult(evidence.id(), request.kind(), request.reason(), true, revision,
                        evidence.status(), after, affected(queries, evidence, revision, Map.of(evidence.id(), after),
                                revision));
            }
        }
        return mutation.run(WorkspaceMutation.Target.existing(request.workspace()), storage::openForWrite,
                MemoryStore::recoverAbandonedWork, (store, lock) -> {
                    long before = store.latestPublishedRevision();
                    StoredEvidence evidence = find(store, request.evidenceId(), before);
                    long revision = store.appendDecision(evidence.id(), request.kind(), request.reason());
                    EvidenceStatus after = store.evidence(evidence.id(), revision).orElseThrow().status();
                    return new DecisionResult(evidence.id(), request.kind(), request.reason(), false, revision,
                            evidence.status(), after, affected(store, evidence, before, Map.of(), revision));
                });
    }

    private static StoredEvidence find(MemoryQueries queries, String evidenceId, long revision) {
        return queries.evidence(Objects.requireNonNullElse(evidenceId, ""), revision)
                .orElseThrow(() -> new InvalidRequest("unknown evidence " + evidenceId));
    }

    private static EvidenceStatus hypothetical(StoredEvidence evidence, DecisionKind kind) {
        List<DecisionKind> decisions = Stream.concat(evidence.decisions().stream().map(StoredEvidence.Decision::kind),
                Stream.of(kind)).toList();
        return EvidenceStatus.replay(evidence.autoFlags(), decisions);
    }

    /**
     * Rows of the default lookup selection (gaps of the default working scope) of every published snapshot the
     * evidence may serve, sharing a key with it, whose result differs between the two views.
     */
    private static List<DecisionResult.AffectedRow> affected(MemoryQueries queries, StoredEvidence evidence,
            long beforeRevision, Map<String, EvidenceStatus> overrides, long afterRevision) {
        Set<String> evidenceKeys = new HashSet<>(evidence.keys().keys().values());
        MemoryMatcher before = new MemoryMatcher(queries, beforeRevision, Map.of());
        MemoryMatcher after = new MemoryMatcher(queries, afterRevision, overrides);
        List<DecisionResult.AffectedRow> affected = new ArrayList<>();
        for (SnapshotInfo snapshot : queries.allPublishedSnapshots()) {
            if (!evidence.evidence().reuseScope().permits(snapshot.ref().dataset())
                    || !snapshot.source().sourceLanguage().equals(evidence.evidence().content().sourceLanguage())) {
                continue;
            }
            List<MemoryMatcher.Target> targets = new ArrayList<>();
            queries.forEachSourceRow(snapshot.ref(), row -> {
                MemoryMatcher.Target target = new MemoryMatcher.Target(snapshot.ref().toString(),
                        snapshot.ref().dataset(), snapshot.source().sourceLanguage(), row);
                if (WorkingScope.includes(row.scope(), false) && Text.isBlank(row.suppliedLabel())
                        && target.keys().keys().values().stream().anyMatch(evidenceKeys::contains)) {
                    targets.add(target);
                }
            });
            List<MatchResult> was = before.match(targets);
            List<MatchResult> now = after.match(targets);
            for (int i = 0; i < targets.size(); i++) {
                if (!was.get(i).equals(now.get(i))) {
                    affected.add(new DecisionResult.AffectedRow(snapshot.ref().toString(),
                            targets.get(i).row().rowKey(), was.get(i), now.get(i)));
                }
            }
        }
        return affected;
    }
}
