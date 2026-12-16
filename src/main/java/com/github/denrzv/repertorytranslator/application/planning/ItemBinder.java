package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.application.memory.LookupService;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.memory.MatchForm;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.domain.planning.ContextHash;
import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.FlatStrategy;
import com.github.denrzv.repertorytranslator.domain.planning.GlossaryApplicability;
import com.github.denrzv.repertorytranslator.domain.planning.HintSelection;
import com.github.denrzv.repertorytranslator.domain.planning.PathGraph;
import com.github.denrzv.repertorytranslator.domain.planning.PlanRow;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TermMatch;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Binds scheduled rows to units, glossary entries, hints, effective inputs and eligibility (design D4, D5). */
final class ItemBinder {

    private final PlanInputs inputs;
    private final SnapshotModel model;
    private final MemoryLookup memory;
    private final GlossaryApplicability glossary;

    ItemBinder(PlanInputs inputs, SnapshotModel model, MemoryLookup memory) {
        this.inputs = inputs;
        this.model = model;
        this.memory = memory;
        this.glossary = new GlossaryApplicability(inputs.activeEntries(), inputs.sourceLanguage(),
                PlanInputs.TARGET_LANGUAGE, inputs.snapshot().ref().dataset().value());
    }

    /** The route of a scheduled row from its memory decision. */
    Route route(MatchResult result) {
        if (result.decision() == ReuseDecision.REUSABLE) {
            return Route.MEMORY;
        }
        return inputs.memoryOnly() ? Route.UNMATCHED : Route.PROVIDER;
    }

    /** A parented segment's memory result describes the whole path, so it never routes to memory. */
    private Route route(MatchResult result, boolean parentedSegment) {
        if (!parentedSegment) {
            return route(result);
        }
        return inputs.memoryOnly() ? Route.UNMATCHED : Route.PROVIDER;
    }

    PlannedItem bind(int i) {
        PlanRow row = model.row(i);
        MatchResult result = memory.result(i);
        boolean segment = row.kind() == PathKind.FLAT && inputs.flatStrategy() == FlatStrategy.SEGMENTS;
        List<String> ancestors;
        String unitText;
        String flatParentRowKey = null;
        if (row.kind() == PathKind.RESOLVED) {
            ancestors = model.ancestors(i);
            unitText = row.sourceText();
        } else if (segment) {
            SnapshotModel.FlatSegment derived = model.flatSegment(i);
            if (derived.parent() == PathGraph.NONE) {
                ancestors = List.of();
            } else {
                ancestors = List.of(model.row(derived.parent()).sourceText());
                flatParentRowKey = model.row(derived.parent()).rowKey();
            }
            unitText = derived.text();
        } else {
            ancestors = List.of();
            unitText = row.sourceText();
        }
        boolean parentedSegment = flatParentRowKey != null;
        Route route = route(result, parentedSegment);
        Strategy strategy = row.kind() == PathKind.RESOLVED || segment ? Strategy.TREE_LABEL : Strategy.FLAT_PATH;
        TranslationUnit unit = TranslationUnit.of(inputs.sourceLanguage(), PlanInputs.TARGET_LANGUAGE, strategy,
                ancestors, unitText);
        String rootText = row.kind() == PathKind.RESOLVED
                ? (ancestors.isEmpty() ? row.sourceText() : ancestors.getFirst()) : row.sourceText();
        String glossaryText = segment ? unitText : row.sourceText();
        List<GlossaryEntry> entries = glossary.applicable(TermMatch.words(glossaryText), row.kind(), rootText);
        HintSelection.Hints hints = parentedSegment ? HintSelection.Hints.NONE
                : HintSelection.select(result, memory::transmittableAssumingTarget);
        EffectiveInput input = EffectiveInput.of(unit.unitId(), entries.stream().map(EffectiveInput.Term::of)
                .toList(), hints.texts());
        MatchForm reused = route == Route.MEMORY ? result.forms().getFirst() : null;
        boolean reusedPermitted = reused == null || reused.evidenceIds().stream().allMatch(memory::transmittable);
        DispatchEligibility.Values eligibility = DispatchEligibility.of(route, inputs.memoryOnly(),
                inputs.snapshotPermitted(), reusedPermitted);
        String digest = LookupDigest.of(result, policies(result));
        List<String> entryIds = entries.stream().map(GlossaryEntry::entryId).toList();
        String contextHash = ContextHash.of(unit.unitId(), input.effectiveInputId(), entryIds,
                result.decision().name(), tier(result), digest, eligibility);
        return new PlannedItem(i, route, result, digest, unit, entryIds, input, hints.excludedByRights(),
                reused == null ? null : reused.text(), reused == null ? null : reused.evidenceIds(), eligibility,
                hypotheticalBlock(route, reused), contextHash, flatParentRowKey, segment);
    }

    static String tier(MatchResult result) {
        return result.tier() == null ? LookupService.NO_TIER : result.tier().name();
    }

    private Map<String, Integer> policies(MatchResult result) {
        Map<String, Integer> policies = new TreeMap<>();
        result.forms().stream().map(MatchForm::sourceDatasets).flatMap(List::stream)
                .forEach(d -> policies.put(d, memory.policyVersion(d)));
        return policies;
    }

    /** The verification block under the estimation hypothesis: only evidence of other snapshots can block. */
    private String hypotheticalBlock(Route route, MatchForm reused) {
        boolean permitted = reused == null
                || reused.evidenceIds().stream().allMatch(memory::transmittableAssumingTarget);
        return DispatchEligibility.reason(DispatchEligibility.of(route, false, true, permitted).remoteVerification());
    }
}
