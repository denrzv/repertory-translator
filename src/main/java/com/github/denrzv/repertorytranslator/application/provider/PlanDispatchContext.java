package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A stored plan as dispatch sees it now: the plan definition, the snapshot's current external-processing right,
 * the pinned translation price role (null when none is pinned) and every {@code PROVIDER} item with the problems
 * found by reading rights, evidence and glossary approval at load time, not from the plan (design D9, condition 3).
 */
public record PlanDispatchContext(DispatchPlan plan, RightsDecision externalProcessing,
        EstimateProfile.Role translationRole, List<ContextItem> items) {

    /**
     * One item with its current problems: its stored eligibility, glossary entries no longer approved, and
     * transmitted hints no longer supported by active, transmittable evidence.
     */
    public record ContextItem(DispatchItem item, List<Refusal> eligibility, List<Refusal> glossary,
            List<Refusal> hints) {

        public ContextItem {
            Objects.requireNonNull(item, "item");
            eligibility = List.copyOf(eligibility);
            glossary = List.copyOf(glossary);
            hints = List.copyOf(hints);
        }
    }

    public PlanDispatchContext {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(externalProcessing, "externalProcessing");
        items = List.copyOf(items);
    }

    /** Plan-level problems: a memory-only plan, or a snapshot that does not permit external processing now. */
    public List<Refusal> planProblems() {
        List<Refusal> problems = new ArrayList<>();
        if (plan.memoryOnly()) {
            problems.add(Refusal.of(RefusalReason.MEMORY_ONLY));
        }
        if (externalProcessing != RightsDecision.PERMITTED) {
            problems.add(new Refusal(RefusalReason.EXTERNAL_PROCESSING_NOT_PERMITTED, externalProcessing.name()));
        }
        return problems;
    }

    /**
     * The current problems of the items at {@code positions}: stored eligibility always, glossary approval when
     * the request transmits glossary entries for them, hint evidence when it transmits their hints.
     */
    public List<Refusal> itemProblems(Collection<Integer> positions, boolean glossaryTransmitted,
            boolean hintsTransmitted) {
        Map<Integer, ContextItem> byPosition = byPosition();
        List<Refusal> problems = new ArrayList<>();
        for (int position : positions) {
            ContextItem item = byPosition.get(position);
            if (item == null) {
                problems.add(new Refusal(RefusalReason.ITEM_NOT_ELIGIBLE, "position " + position));
            } else {
                problems.addAll(item.eligibility());
                problems.addAll(glossaryTransmitted ? item.glossary() : List.of());
                problems.addAll(hintsTransmitted ? item.hints() : List.of());
            }
        }
        return problems;
    }

    private Map<Integer, ContextItem> byPosition() {
        Map<Integer, ContextItem> map = new HashMap<>();
        items.forEach(i -> map.put(i.item().position(), i));
        return map;
    }
}
