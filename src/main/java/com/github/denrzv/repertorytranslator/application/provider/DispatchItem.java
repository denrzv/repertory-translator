package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import java.util.Objects;

/**
 * One stored {@code PROVIDER} item of a published plan: its position and row, its unit and effective input as
 * stored, and its stored remote-translation eligibility. Its text form shows identities only.
 */
public record DispatchItem(int position, String rowKey, TranslationUnit unit, EffectiveInput input,
        String remoteTranslation) {

    public DispatchItem {
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(remoteTranslation, "remoteTranslation");
    }

    @Override
    public String toString() {
        return "DispatchItem[position=" + position + ", effectiveInputId=" + input.effectiveInputId() + "]";
    }
}
