package com.github.denrzv.repertorytranslator.application.provider;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Optional;

/** Reads plan dispatch contexts from a workspace, opening a fresh read-only connection per load. */
public final class WorkspacePlanContexts implements PlanContextSource {

    private final ProviderStorage storage;
    private final PlanContextLoader loader;
    private final Path workspace;

    public WorkspacePlanContexts(ProviderStorage storage, PlanContextLoader loader, Path workspace) {
        this.storage = storage;
        this.loader = loader;
        this.workspace = workspace;
    }

    @Override
    public Optional<PlanDispatchContext> load(long planId) {
        try (ProviderQueries queries = storage.openProviderForRead(workspace)) {
            return loader.load(queries, planId);
        }
    }

    @Override
    public Optional<PlanDispatchContext> load(long planId, Collection<Integer> positions) {
        try (ProviderQueries queries = storage.openProviderForRead(workspace)) {
            return loader.load(queries, planId, positions);
        }
    }
}
