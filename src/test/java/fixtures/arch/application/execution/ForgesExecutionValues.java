package fixtures.arch.application.execution;

import fixtures.arch.domain.execution.Attempt;
import fixtures.arch.domain.execution.TranslationCandidate;

/** Architecture fixture: a service that creates execution values outside RunOrchestrator. */
public final class ForgesExecutionValues {

    public Object[] forge() {
        return new Object[] {new Attempt(), new TranslationCandidate()};
    }
}
