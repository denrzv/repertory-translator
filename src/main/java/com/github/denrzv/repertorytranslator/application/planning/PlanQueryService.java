package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code plan show} and {@code plan list}. Both are read-only and read one consistent state. {@code show} returns
 * the stored report and items unchanged, plus a live {@code currentVersions} section that is never stored.
 */
public final class PlanQueryService {

    private final PlanStorage storage;

    public PlanQueryService(PlanStorage storage) {
        this.storage = storage;
    }

    /** The pinned and latest memory revision and glossary version, read live. */
    public record CurrentVersions(long pinnedMemoryRevision, long latestMemoryRevision, int pinnedGlossaryVersion,
            int latestGlossaryVersion) {

        public boolean memoryNewer() {
            return latestMemoryRevision > pinnedMemoryRevision;
        }

        public boolean glossaryNewer() {
            return latestGlossaryVersion > pinnedGlossaryVersion;
        }
    }

    /** A stored plan with its items in position order and the live versions. */
    public record Shown(StoredPlan plan, List<String> itemJsons, CurrentVersions currentVersions) {

        public Shown {
            itemJsons = List.copyOf(itemJsons);
        }
    }

    public Shown show(long planId, Path workspace) {
        try (PlanQueries queries = storage.openPlanForRead(workspace)) {
            return queries.consistent(() -> {
                StoredPlan plan = queries.plan(planId)
                        .orElseThrow(() -> new InvalidRequest("unknown plan " + planId));
                List<String> items = new ArrayList<>();
                queries.forEachItemJson(planId, items::add);
                CurrentVersions current = new CurrentVersions(plan.memoryRevision(),
                        queries.latestPublishedRevision(), plan.glossaryVersion(), queries.glossaryVersion());
                return new Shown(plan, items, current);
            });
        }
    }

    public StoredPlan plan(long planId, Path workspace) {
        try (PlanQueries queries = storage.openPlanForRead(workspace)) {
            return queries.consistent(() -> queries.plan(planId)
                    .orElseThrow(() -> new InvalidRequest("unknown plan " + planId)));
        }
    }

    public List<StoredPlan> list(Path workspace) {
        try (PlanQueries queries = storage.openPlanForRead(workspace)) {
            return queries.consistent(queries::plans);
        }
    }
}
