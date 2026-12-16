package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.coverage.SnapshotSelection;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.memory.LookupService;
import com.github.denrzv.repertorytranslator.domain.estimate.Budget;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateItem;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.planning.FlatStrategy;
import com.github.denrzv.repertorytranslator.domain.planning.Mode;
import com.github.denrzv.repertorytranslator.domain.planning.PathRanker;
import com.github.denrzv.repertorytranslator.domain.planning.PlanSelection;
import com.github.denrzv.repertorytranslator.domain.planning.Priority;
import com.github.denrzv.repertorytranslator.domain.planning.SelectionRejected;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code plan preview} and {@code plan create} (design D2, D7). Both run the same {@code computePlan}. Preview takes
 * no lock and writes nothing; create runs under the shared mutation lifecycle, computes the digest under the lock,
 * and stores the plan in staged batches unless a published plan already has that digest.
 */
public final class PlanService {

    public static final String CREATED = "CREATED";
    public static final String ALREADY_PLANNED = "ALREADY_PLANNED";

    private final WorkspaceMutation mutation;
    private final PlanStorage storage;
    private final ProfileReader profiles;
    private final ReportCodec codec;

    public PlanService(WorkspaceMutation mutation, PlanStorage storage, ProfileReader profiles, ReportCodec codec) {
        this.mutation = mutation;
        this.storage = storage;
        this.profiles = profiles;
        this.codec = codec;
    }

    /** A rendered plan: its digest, item count, canonical report and per-item JSON in plan order. */
    public record Rendered(String digest, long items, String reportJson, List<String> itemJsons) {

        public Rendered {
            itemJsons = List.copyOf(itemJsons);
        }
    }

    /** The result of {@code plan create}: {@code CREATED} or {@code ALREADY_PLANNED}, and the plan. */
    public record Created(String status, long planId, Rendered plan) {
    }

    public Rendered preview(PlanRequest request) {
        try (PlanQueries queries = storage.openPlanForRead(request.workspace())) {
            return render(PlanComputation.compute(queries, resolve(queries, request)));
        }
    }

    public Created create(PlanRequest request) {
        WorkspaceMutation.Target target = new WorkspaceMutation.Target(request.workspace(), request.profile(),
                WorkspaceMutation.Creation.REQUIRE_EXISTING, null);
        return mutation.run(target, storage::openPlanForWrite, PlanStore::recoverAbandonedWork, (store, lock) -> {
            ComputedPlan plan = PlanComputation.compute(store, resolve(store, request));
            if (plan.itemCount() == 0) {
                throw new InputRejected("the plan has no scheduled item; nothing was stored");
            }
            var existing = store.publishedPlan(plan.digest());
            if (existing.isPresent()) {
                long id = existing.get();
                return new Created(ALREADY_PLANNED, id, stored(store, id));
            }
            Rendered rendered = render(plan);
            long id = PlanWriter.write(store, plan, rendered, codec);
            return new Created(CREATED, id, rendered);
        });
    }

    /**
     * Test evidence over the domain API (design D11): the estimate inputs of every item in plan order, each
     * item's round, and the cumulative complete paths in the reporting scope after each round.
     */
    public record Analysis(List<EstimateItem> items, List<Integer> rounds, List<Long> completeAfterRound,
            long currentComplete) {

        public Analysis {
            items = List.copyOf(items);
            rounds = List.copyOf(rounds);
            completeAfterRound = List.copyOf(completeAfterRound);
        }
    }

    public Analysis analyze(PlanRequest request) {
        try (PlanQueries queries = storage.openPlanForRead(request.workspace())) {
            ComputedPlan plan = PlanComputation.compute(queries, resolve(queries, request));
            List<Integer> rounds = plan.items().stream().map(r -> r.rank().round()).toList();
            List<Long> after = plan.paths().afterRound().stream().map(s -> s.complete()).toList();
            return new Analysis(PlanComputation.estimateItems(plan.model(), plan.items()), rounds, after,
                    plan.paths().current().complete());
        }
    }

    private Rendered render(ComputedPlan plan) {
        List<String> items = new ArrayList<>(plan.items().size());
        plan.items().forEach(r -> items.add(codec.encode(PlanReport.item(plan, r))));
        return new Rendered(plan.digest(), plan.itemCount(), codec.encode(PlanReport.report(plan)), items);
    }

    private static Rendered stored(PlanQueries queries, long planId) {
        StoredPlan plan = queries.plan(planId).orElseThrow();
        List<String> items = new ArrayList<>();
        queries.forEachItemJson(planId, items::add);
        return new Rendered(plan.planDigest(), plan.itemCount(), plan.reportJson(), items);
    }

    /** Resolves and validates every input before any row is read (design D2, step 1). */
    private PlanInputs resolve(PlanQueries queries, PlanRequest request) {
        DatasetId dataset = SnapshotSelection.dataset(request.datasetId());
        SnapshotInfo snapshot = SnapshotSelection.select(dataset, request.snapshot(),
                queries.publishedSnapshots(dataset));
        PlanSelection selection = selection(request.filters());
        Mode mode = option(() -> request.mode() == null ? Mode.FILL_MISSING : Mode.parse(request.mode()));
        Priority priority = option(() -> request.priority() == null ? Priority.PATH_COVERAGE
                : Priority.parse(request.priority()));
        int batch = batchSize(request.rankBatchSize());
        Budget budget = request.budget() == null ? null : option(() -> Budget.parse(request.budget()));
        FlatStrategy flatStrategy = option(() -> request.flatStrategy() == null ? FlatStrategy.PATH
                : FlatStrategy.parse(request.flatStrategy()));
        long revision = LookupService.revision(queries, request.memoryRevision());
        int version = glossaryVersion(queries, request.glossaryVersion());
        List<GlossaryEntry> active = queries.glossaryEntries(version).stream().filter(e -> e.activeAt(version))
                .toList();
        ProfileReader.LoadedProfile profile = request.profile() == null ? null : profiles.read(request.profile());
        return new PlanInputs(snapshot, selection, mode, request.memoryOnly(), priority, batch, revision, version,
                active, profile, budget, flatStrategy);
    }

    private static PlanSelection selection(PlanRequest.Filters f) {
        try {
            return new PlanSelection(f.allScopes(), f.chapters(), f.subtrees(), f.subtreeIds(), f.rows(), f.ids(),
                    f.terms(), f.states(), f.memoryDecisions());
        } catch (SelectionRejected e) {
            throw new InvalidRequest(e.getMessage(), e);
        }
    }

    private static int batchSize(Integer requested) {
        int batch = requested == null ? PlanRequest.DEFAULT_BATCH : requested;
        if (batch < PathRanker.MIN_BATCH || batch > PathRanker.MAX_BATCH) {
            throw new InvalidRequest("invalid --rank-batch-size " + batch + ": expected 1 to 10000");
        }
        return batch;
    }

    private static int glossaryVersion(PlanQueries queries, Integer requested) {
        int current = queries.glossaryVersion();
        if (requested == null) {
            return current;
        }
        if (requested < 0 || requested > current) {
            throw new InvalidRequest("unknown glossary version " + requested + "; the current version is " + current);
        }
        return requested;
    }

    private static <T> T option(java.util.function.Supplier<T> parse) {
        try {
            return parse.get();
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest(e.getMessage(), e);
        }
    }
}
