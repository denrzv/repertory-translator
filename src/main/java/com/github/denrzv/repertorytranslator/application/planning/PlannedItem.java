package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import java.util.List;

/**
 * One scheduled row bound to its unit, applicable entries, transmitted hints, effective input, eligibility and
 * context hash (design D2, step 6). {@code reuseText} and {@code reuseEvidence} are set for {@code MEMORY} items
 * only. {@code hypotheticalBlock} is the reason that blocks remote verification under the estimation hypothesis,
 * or null. {@code segmentStrategy} marks a flat row planned with the segment strategy; its
 * {@code flatParentRowKey} is the derived parent row key, or null for a root.
 */
record PlannedItem(int row, Route route, MatchResult result, String lookupDigest, TranslationUnit unit,
        List<String> entryIds, EffectiveInput input, int hintsExcluded, String reuseText,
        List<String> reuseEvidence, DispatchEligibility.Values eligibility, String hypotheticalBlock,
        String contextHash, String flatParentRowKey, boolean segmentStrategy) {

    PlannedItem {
        entryIds = List.copyOf(entryIds);
        reuseEvidence = reuseEvidence == null ? null : List.copyOf(reuseEvidence);
    }
}
