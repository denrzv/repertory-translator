package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.application.coverage.SnapshotSelection;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.memory.MatchForm;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Looks up rows of one published snapshot against memory at one revision (design D5). Read-only: it takes no
 * lock and writes nothing. Rows are resolved in source order in chunks of {@value #CHUNK}.
 */
public final class LookupService {

    /** The row selection without {@code --rows all}. */
    public static final String GAPS = "gaps";
    /** The row selection with {@code --rows all}. */
    public static final String ALL = "all";
    /** The tier name reported without a match. */
    public static final String NO_TIER = "NONE";
    static final int CHUNK = 500;

    private final MemoryStorage storage;

    public LookupService(MemoryStorage storage) {
        this.storage = storage;
    }

    /** Streams per-row results to {@code rows} in source order and returns the summary. */
    public LookupReport lookup(LookupRequest request, Consumer<LookupRow> rows) {
        DatasetId dataset = SnapshotSelection.dataset(request.datasetId());
        try (MemoryQueries queries = storage.openForMemoryRead(request.workspace())) {
            SnapshotInfo snapshot = SnapshotSelection.select(dataset, request.snapshot(),
                    queries.publishedSnapshots(dataset));
            long revision = revision(queries, request.revision());
            return new Run(queries, snapshot, revision, request, rows).execute();
        }
    }

    /** Resolves the revision to read: the requested published one, or the latest published, or 0. */
    public static long revision(MemoryQueries queries, Long requested) {
        if (requested == null) {
            return queries.latestPublishedRevision();
        }
        Revision revision = queries.revision(requested)
                .orElseThrow(() -> new InvalidRequest("unknown memory revision " + requested));
        if (!revision.published()) {
            throw new InvalidRequest("memory revision " + requested + " is not published");
        }
        return requested;
    }

    /** One lookup over one snapshot. */
    private static final class Run {

        private final MemoryQueries queries;
        private final SnapshotInfo snapshot;
        private final long revision;
        private final LookupRequest request;
        private final Consumer<LookupRow> sink;
        private final MemoryMatcher matcher;
        private final List<SourceRow> chunk = new ArrayList<>(CHUNK);
        private final Set<String> wanted;
        private final List<LookupRow> buffered = new ArrayList<>();
        private final Map<ReuseDecision, Long> byDecision = new EnumMap<>(ReuseDecision.class);
        private final Map<String, Long> byTier = new TreeMap<>();
        private long selected;

        Run(MemoryQueries queries, SnapshotInfo snapshot, long revision, LookupRequest request,
                Consumer<LookupRow> sink) {
            this.snapshot = snapshot;
            this.revision = revision;
            this.request = request;
            this.sink = sink;
            this.matcher = new MemoryMatcher(queries, revision, Map.of());
            this.wanted = new LinkedHashSet<>(request.rowKeys());
            this.queries = queries;
        }

        LookupReport execute() {
            queries.forEachSourceRow(snapshot.ref(), this::accept);
            resolveChunk();
            if (!wanted.isEmpty()) {
                Set<String> found = new LinkedHashSet<>();
                buffered.forEach(r -> found.add(r.rowKey()));
                List<String> unknown = wanted.stream().filter(k -> !found.contains(k)).toList();
                if (!unknown.isEmpty()) {
                    throw new InvalidRequest("unknown row key " + String.join(", ", unknown) + " in snapshot "
                            + snapshot.ref());
                }
                buffered.forEach(sink);
            }
            return new LookupReport(snapshot, revision, WorkingScope.name(request.allScopes()),
                    request.allRows() ? ALL : GAPS, selected, byDecision, byTier, matcher.appliedPolicies());
        }

        private void accept(SourceRow row) {
            if (!selected(row)) {
                return;
            }
            chunk.add(row);
            if (chunk.size() >= CHUNK) {
                resolveChunk();
            }
        }

        private boolean selected(SourceRow row) {
            if (!wanted.isEmpty()) {
                return wanted.contains(row.rowKey());
            }
            return WorkingScope.includes(row.scope(), request.allScopes())
                    && (request.allRows() || Text.isBlank(row.suppliedLabel()));
        }

        private void resolveChunk() {
            if (chunk.isEmpty()) {
                return;
            }
            List<MemoryMatcher.Target> targets = chunk.stream().map(r -> new MemoryMatcher.Target(
                    snapshot.ref().toString(), snapshot.ref().dataset(), snapshot.source().sourceLanguage(), r))
                    .toList();
            List<MatchResult> results = matcher.match(targets);
            for (int i = 0; i < results.size(); i++) {
                emit(chunk.get(i), results.get(i));
            }
            chunk.clear();
        }

        private void emit(SourceRow row, MatchResult result) {
            selected++;
            byDecision.merge(result.decision(), 1L, Long::sum);
            byTier.merge(result.tier() == null ? NO_TIER : result.tier().name(), 1L, Long::sum);
            Map<String, Integer> policies = new TreeMap<>();
            result.forms().stream().map(MatchForm::sourceDatasets).flatMap(List::stream)
                    .forEach(d -> policies.put(d, matcher.policyVersion(new DatasetId(d))));
            Map<String, Integer> capping = result.cappedByPolicy() ? policies : Map.of();
            LookupRow lookupRow = new LookupRow(snapshot.ref().toString(), revision, row.rowKey(), row.nativeId(),
                    row.sourceText(), row.quarantineReasons(), result, policies, capping);
            if (wanted.isEmpty()) {
                sink.accept(lookupRow);
            } else {
                buffered.add(lookupRow);
            }
        }
    }
}
