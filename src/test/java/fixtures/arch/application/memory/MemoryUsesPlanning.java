package fixtures.arch.application.memory;

import fixtures.arch.application.planning.PlanningService;

/** Fixture: violates the rule that memory and glossary never depend on planning. */
public final class MemoryUsesPlanning {

    PlanningService planning() {
        return new PlanningService();
    }
}
