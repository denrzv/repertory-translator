package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import java.util.List;

/**
 * One plan item as written: its row, unit and effective input (inserted if absent), route, memory result,
 * applicable entries, eligibility, context hash, round, credit and its canonical per-item JSON.
 */
public record ItemRecord(int position, String rowKey, TranslationUnit unit, EffectiveInput input, String route,
        String labelState, String memoryDecision, String memoryTier, String memoryResultSha256, String reuseText,
        List<String> reuseEvidenceIds, List<String> glossaryEntryIds, int hintsExcluded, String localApply,
        String remoteTranslation, String remoteVerification, String contextHash, int round, int credit,
        String itemJson) {

    public ItemRecord {
        reuseEvidenceIds = reuseEvidenceIds == null ? null : List.copyOf(reuseEvidenceIds);
        glossaryEntryIds = List.copyOf(glossaryEntryIds);
    }
}
