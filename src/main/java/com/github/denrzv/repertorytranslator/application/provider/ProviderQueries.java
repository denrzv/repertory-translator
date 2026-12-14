package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.application.planning.PlanQueries;
import java.util.List;
import java.util.Optional;

/** Read-only provider reads of published plans, on top of the planning, memory and glossary reads. */
public interface ProviderQueries extends PlanQueries {

    /** The dispatch-relevant definition of a published plan. */
    Optional<DispatchPlan> dispatchPlan(long planId);

    /** The plan's {@code PROVIDER} items in position order. */
    List<DispatchItem> providerItems(long planId);

    /** Every stored item of a published plan, in position order, with its route and frozen inputs. */
    List<StoredPlanItem> planItems(long planId);
}
