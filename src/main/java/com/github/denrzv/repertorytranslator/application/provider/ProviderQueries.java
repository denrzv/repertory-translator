package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.application.planning.PlanQueries;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Read-only provider reads of published plans, on top of the planning, memory and glossary reads. */
public interface ProviderQueries extends PlanQueries {

    /** The dispatch-relevant definition of a published plan. */
    Optional<DispatchPlan> dispatchPlan(long planId);

    /** The plan's {@code PROVIDER} items in position order. */
    List<DispatchItem> providerItems(long planId);

    /** The plan's {@code PROVIDER} items at the given positions, in position order; no other item is read. */
    List<DispatchItem> providerItems(long planId, Collection<Integer> positions);

    /**
     * The subset of {@code entryIds} whose glossary entries are approved and active at {@code version}; no other
     * entry is read.
     */
    Set<String> activeGlossaryEntries(int version, Collection<String> entryIds);

    /** Every stored item of a published plan, in position order, with its route and frozen inputs. */
    List<StoredPlanItem> planItems(long planId);
}
