package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import java.util.List;
import java.util.Objects;

/**
 * One stored item of a published plan with its route, unit, effective input and planning-time eligibility. Its
 * text form shows identities only, never source text, hints or glossary terms.
 */
public record StoredPlanItem(int position, String rowKey, Route route, TranslationUnit unit, EffectiveInput input,
        String localApply, String remoteTranslation, String remoteVerification, String reuseText,
        List<String> reuseEvidenceIds, String flatParentRowKey, boolean segmentStrategy) {

    public StoredPlanItem(int position, String rowKey, Route route, TranslationUnit unit, EffectiveInput input,
            String localApply, String remoteTranslation, String remoteVerification, String reuseText,
            List<String> reuseEvidenceIds) {
        this(position, rowKey, route, unit, input, localApply, remoteTranslation, remoteVerification, reuseText,
                reuseEvidenceIds, null, false);
    }

    public StoredPlanItem {
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(route, "route");
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(localApply, "localApply");
        Objects.requireNonNull(remoteTranslation, "remoteTranslation");
        Objects.requireNonNull(remoteVerification, "remoteVerification");
        reuseEvidenceIds = reuseEvidenceIds == null ? null : List.copyOf(reuseEvidenceIds);
    }

    @Override
    public String toString() {
        return "StoredPlanItem[position=" + position + ", rowKey=" + rowKey + ", route=" + route
                + ", effectiveInputId=" + input.effectiveInputId() + "]";
    }
}
