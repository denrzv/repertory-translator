package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.accounting.BudgetReservationView;
import com.github.denrzv.repertorytranslator.domain.accounting.UnresolvedCharge;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Read-only run status: state, coverage counts, failures, balances and unresolved charges. */
public final class RunStatusService {

    private final RunQueryStorage storage;

    public RunStatusService(RunQueryStorage storage) {
        this.storage = Objects.requireNonNull(storage, "storage");
    }

    /** One terminal failure or unresolved work item, without source or translation text. */
    public record Failure(int position, WorkItemKind kind, WorkItemState state, String reason) {
    }

    /** The persisted status of one published run. */
    public record Status(long runId, long planId, String planDigest, ProviderName provider, RunState state,
            long scheduledPlanItems, long candidateCount, int workItems, Map<String, Integer> byKind,
            Map<String, Integer> byState, List<Failure> failures, BudgetReservationView reservation,
            List<UnresolvedCharge> unresolvedCharges) {

        public Status {
            byKind = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(byKind));
            byState = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(byState));
            failures = List.copyOf(failures);
            unresolvedCharges = List.copyOf(unresolvedCharges);
        }

        /** True when at least one work item is not successful or work remains. */
        public boolean partialCoverage() {
            return byState.getOrDefault(WorkItemState.SUCCEEDED.name(), 0) < workItems;
        }
    }

    public Status status(long runId, Path workspace) {
        try (RunQueries queries = storage.openRunForRead(workspace)) {
            return queries.status(runId).orElseThrow(() -> new InvalidRequest("unknown run " + runId));
        }
    }
}
