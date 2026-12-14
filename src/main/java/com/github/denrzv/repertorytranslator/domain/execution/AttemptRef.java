package com.github.denrzv.repertorytranslator.domain.execution;

import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import java.util.Objects;

/**
 * The unambiguous composite identity of one attempt: run, work-item position, sequence and operation
 * (execute-translation-runs, design D11). Usage and accounting records refer to attempts through this value.
 */
public record AttemptRef(long runId, int workItemPosition, int sequence, Operation operation) {

    public AttemptRef {
        Objects.requireNonNull(operation, "operation");
        if (runId < 1) {
            throw new IllegalArgumentException("runId must be at least 1");
        }
        if (workItemPosition < 1) {
            throw new IllegalArgumentException("workItemPosition must be at least 1");
        }
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be at least 1");
        }
    }
}
