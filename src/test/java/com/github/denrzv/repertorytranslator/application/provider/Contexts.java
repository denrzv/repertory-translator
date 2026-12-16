package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.util.ArrayList;
import java.util.List;

/** Builds synthetic plan dispatch contexts for unit tests. */
public final class Contexts {

    public static final String DIGEST = "d".repeat(64);

    private final List<PlanDispatchContext.ContextItem> items = new ArrayList<>();
    private RightsDecision right = RightsDecision.PERMITTED;
    private boolean memoryOnly;
    private EstimateProfile.Role role;
    private long planId = 4;
    private String digest = DIGEST;
    private String sourceLanguage = "en";
    private String targetLanguage = "ru";

    public static Contexts plan() {
        return new Contexts();
    }

    public Contexts id(long id, String planDigest) {
        this.planId = id;
        this.digest = planDigest;
        return this;
    }

    public Contexts languages(String source, String target) {
        this.sourceLanguage = source;
        this.targetLanguage = target;
        return this;
    }

    public Contexts right(RightsDecision decision) {
        this.right = decision;
        return this;
    }

    public Contexts memoryOnly() {
        this.memoryOnly = true;
        return this;
    }

    public Contexts role(EstimateProfile.Role translationRole) {
        this.role = translationRole;
        return this;
    }

    public Contexts item(List<String> context, String source) {
        return item(context, source, List.of(), List.of());
    }

    public Contexts item(List<String> context, String source, List<String> hints, List<EffectiveInput.Term> terms) {
        return add(context, source, hints, terms, DispatchEligibility.ELIGIBLE, List.of(), List.of());
    }

    public Contexts add(List<String> context, String source, List<String> hints, List<EffectiveInput.Term> terms,
            String eligibility, List<Refusal> glossaryProblems, List<Refusal> hintProblems) {
        Strategy strategy = context.isEmpty() ? Strategy.FLAT_PATH : Strategy.TREE_LABEL;
        return add(strategy, context, source, hints, terms, eligibility, glossaryProblems, hintProblems);
    }

    /** Adds one segment-strategy tree-label item with its parent path as context (empty without a parent). */
    public Contexts segment(List<String> context, String source) {
        return add(Strategy.TREE_LABEL, context, source, List.of(), List.of(), DispatchEligibility.ELIGIBLE,
                List.of(), List.of());
    }

    private Contexts add(Strategy strategy, List<String> context, String source, List<String> hints,
            List<EffectiveInput.Term> terms, String eligibility, List<Refusal> glossaryProblems,
            List<Refusal> hintProblems) {
        TranslationUnit unit = TranslationUnit.of(sourceLanguage, targetLanguage, strategy, context, source);
        EffectiveInput input = EffectiveInput.of(unit.unitId(), terms, hints);
        int position = items.size() + 1;
        DispatchItem item = new DispatchItem(position, "row" + position, unit, input, eligibility);
        List<Refusal> eligibilityProblems = DispatchEligibility.ELIGIBLE.equals(eligibility) ? List.of()
                : List.of(new Refusal(com.github.denrzv.repertorytranslator.domain.provider.RefusalReason
                        .ITEM_NOT_ELIGIBLE, DispatchEligibility.reason(eligibility)));
        items.add(new PlanDispatchContext.ContextItem(item, eligibilityProblems, glossaryProblems, hintProblems));
        return this;
    }

    public PlanDispatchContext build() {
        DispatchPlan plan = new DispatchPlan(planId, digest, "plan@1", "plan", sourceLanguage, targetLanguage,
                memoryOnly, 1, 0, null, null);
        return new PlanDispatchContext(plan, right, role, items);
    }
}
