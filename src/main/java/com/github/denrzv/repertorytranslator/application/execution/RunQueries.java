package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Read-only run status and successful-candidate queries. Never modifies the workspace. */
public interface RunQueries extends AutoCloseable {

    /** One SUCCEEDED work item position and its stored kind. */
    record SucceededWorkItem(int position, WorkItemKind kind) {

        public SucceededWorkItem {
            Objects.requireNonNull(kind, "kind");
        }
    }

    /** Live plan-item binding read beside one candidate; all fields are null when no live row matches. */
    record LivePlanBinding(Integer position, Boolean snapshotMatches, String unitId, String effectiveInputId) {

        public boolean present() {
            return position != null;
        }
    }

    /** Status, successful candidates with live plan bindings, the frozen run context and SUCCEEDED work items. */
    record ExportData(RunStatusService.Status status, List<RunExportService.Candidate> candidates,
            List<LivePlanBinding> liveBindings, ExecutionContext context,
            List<SucceededWorkItem> succeededWorkItems) {

        public ExportData {
            Objects.requireNonNull(status, "status");
            candidates = List.copyOf(candidates);
            liveBindings = List.copyOf(liveBindings);
            if (candidates.size() != liveBindings.size()) {
                throw new IllegalArgumentException("every candidate needs one live plan binding");
            }
            Objects.requireNonNull(context, "context");
            succeededWorkItems = List.copyOf(succeededWorkItems);
        }
    }

    Optional<RunStatusService.Status> status(long runId);

    Optional<ExportData> exportData(long runId);

    @Override
    void close();
}
