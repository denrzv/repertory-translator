package com.github.denrzv.repertorytranslator.domain.provider;

import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import java.util.List;
import java.util.Objects;

/**
 * One item of a provider request: its opaque request-local key, the effective input it carries, the unit's
 * language pair, strategy, verbatim source and ancestor context, the glossary entries and hints it transmits, the
 * number of hints the provider cannot receive, the glossary entries not applied with their cause, and the plan
 * positions it covers. Its text form shows sizes only.
 */
public record RequestItem(String key, String effectiveInputId, String sourceLanguage, String targetLanguage,
        Strategy strategy, String source, List<String> context, List<EffectiveInput.Term> glossary,
        List<String> hints, int omittedHints, List<NotApplied> glossaryNotApplied, List<Integer> planPositions) {

    /** The cause recorded for hints a provider cannot receive. */
    public static final String HINTS_NOT_SUPPORTED = "HINTS_NOT_SUPPORTED";
    /** The cause recorded for glossary entries not applied. */
    public static final String GLOSSARY_NOT_APPLIED = "GLOSSARY_NOT_APPLIED";

    /** A glossary entry of the effective input that is not applied, with the cause. */
    public record NotApplied(String entryId, String cause) {

        public NotApplied {
            Objects.requireNonNull(entryId, "entryId");
            Objects.requireNonNull(cause, "cause");
        }
    }

    public RequestItem {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(effectiveInputId, "effectiveInputId");
        Objects.requireNonNull(strategy, "strategy");
        Objects.requireNonNull(source, "source");
        context = List.copyOf(context);
        glossary = List.copyOf(glossary);
        hints = List.copyOf(hints);
        glossaryNotApplied = List.copyOf(glossaryNotApplied);
        planPositions = List.copyOf(planPositions);
        if (omittedHints < 0) {
            throw new IllegalArgumentException("omittedHints must not be negative");
        }
    }

    /** The same item under another key. */
    public RequestItem withKey(String newKey) {
        return new RequestItem(newKey, effectiveInputId, sourceLanguage, targetLanguage, strategy, source, context,
                glossary, hints, omittedHints, glossaryNotApplied, planPositions);
    }

    public long sourceCodePoints() {
        return Text.codePoints(source);
    }

    @Override
    public String toString() {
        return "RequestItem[key=" + key + ", effectiveInputId=" + effectiveInputId + ", sourceCodePoints="
                + sourceCodePoints() + ", contextTexts=" + context.size() + ", glossaryEntries=" + glossary.size()
                + ", hints=" + hints.size() + ", omittedHints=" + omittedHints + ", glossaryNotApplied="
                + glossaryNotApplied.size() + ", planPositions=" + planPositions.size() + "]";
    }
}
