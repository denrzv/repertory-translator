package com.github.denrzv.repertorytranslator.application.planning;

import java.nio.file.Path;
import java.util.List;

/**
 * The options of {@code plan preview} and {@code plan create}. Null means not given: the mode defaults to
 * {@code fill-missing}, the priority to {@code path-coverage}, the flat strategy to {@code path}, the batch size to
 * {@value #DEFAULT_BATCH}, and the memory revision and glossary version to the latest.
 */
public record PlanRequest(String datasetId, String snapshot, Filters filters, String mode, boolean memoryOnly,
        String priority, Integer rankBatchSize, Long memoryRevision, Integer glossaryVersion, Path profile,
        String budget, Path workspace, String flatStrategy) {

    public static final int DEFAULT_BATCH = 100;

    /** The request without the flat strategy option, which defaults to {@code path}. */
    public PlanRequest(String datasetId, String snapshot, Filters filters, String mode, boolean memoryOnly,
            String priority, Integer rankBatchSize, Long memoryRevision, Integer glossaryVersion, Path profile,
            String budget, Path workspace) {
        this(datasetId, snapshot, filters, mode, memoryOnly, priority, rankBatchSize, memoryRevision, glossaryVersion,
                profile, budget, workspace, null);
    }

    /** The selection filters as given. */
    public record Filters(boolean allScopes, List<String> chapters, List<String> subtrees, List<String> subtreeIds,
            List<String> rows, List<String> ids, List<String> terms, List<String> states,
            List<String> memoryDecisions) {

        public Filters {
            chapters = List.copyOf(chapters);
            subtrees = List.copyOf(subtrees);
            subtreeIds = List.copyOf(subtreeIds);
            rows = List.copyOf(rows);
            ids = List.copyOf(ids);
            terms = List.copyOf(terms);
            states = List.copyOf(states);
            memoryDecisions = List.copyOf(memoryDecisions);
        }

        /** No filter. */
        public static Filters none(boolean allScopes) {
            return new Filters(allScopes, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                    List.of(), List.of());
        }
    }
}
