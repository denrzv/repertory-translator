package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.memory.MatchForm;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Rule {@code tm-hint-v1}: the memory hints a provider input would carry. For a {@code SUGGESTION} or {@code HINT}
 * decision they are the transmittable target forms in lookup order, at most {@value #MAX_HINTS}. A form is
 * transmittable only when every supporting evidence entry permits external processing. Only the form text is
 * transmitted. Excluded forms are counted; evidence and decisions are never changed.
 */
public final class HintSelection {

    public static final String VERSION = "tm-hint-v1";
    public static final int MAX_HINTS = 3;
    public static final String EXCLUDED_REASON = "HINT_EXCLUDED_BY_RIGHTS";

    /** The transmitted hint texts and the number of forms excluded by rights. */
    public record Hints(List<String> texts, int excludedByRights) {

        public static final Hints NONE = new Hints(List.of(), 0);

        public Hints {
            texts = List.copyOf(texts);
        }
    }

    private HintSelection() {
    }

    /**
     * @param transmittable whether one evidence entry may be transmitted under the estimation hypothesis
     */
    public static Hints select(MatchResult result, Predicate<String> transmittable) {
        if (result.decision() != ReuseDecision.SUGGESTION && result.decision() != ReuseDecision.HINT) {
            return Hints.NONE;
        }
        List<String> texts = new ArrayList<>();
        int excluded = 0;
        for (MatchForm form : result.forms()) {
            if (!form.evidenceIds().stream().allMatch(transmittable)) {
                excluded++;
            } else if (texts.size() < MAX_HINTS) {
                texts.add(form.text());
            }
        }
        return new Hints(texts, excluded);
    }
}
