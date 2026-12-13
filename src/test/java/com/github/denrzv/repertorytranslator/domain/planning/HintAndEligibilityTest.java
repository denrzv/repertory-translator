package com.github.denrzv.repertorytranslator.domain.planning;

import static com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility.ELIGIBLE;
import static com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility.NOT_APPLICABLE;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.memory.KeyKind;
import com.github.denrzv.repertorytranslator.domain.memory.MatchForm;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HintAndEligibilityTest {

    private static final String DENIED = "e-denied";
    private static final String PERMITTED = "e-permitted";

    private static MatchForm form(String text, String... evidence) {
        return new MatchForm(text, text, 1, Map.of(), List.of(evidence), List.of("b"));
    }

    private static MatchResult result(ReuseDecision decision, MatchForm... forms) {
        return new MatchResult(decision, KeyKind.TEXT, List.of(forms), 0, false, List.of());
    }

    @Test
    void crossDatasetReuseIsNotExternalProcessing() {
        HintSelection.Hints hints = HintSelection.select(result(ReuseDecision.HINT, form("ночью", DENIED)),
                Set.of(PERMITTED)::contains);
        assertThat(hints.texts()).isEmpty();
        assertThat(hints.excludedByRights()).isEqualTo(1);
    }

    @Test
    void hintFromPermittedEvidenceTransmitted() {
        HintSelection.Hints hints = HintSelection.select(result(ReuseDecision.HINT, form("a", DENIED),
                form("b", PERMITTED), form("c", PERMITTED, DENIED)), Set.of(PERMITTED)::contains);
        assertThat(hints.texts()).containsExactly("b");
        assertThat(hints.excludedByRights()).isEqualTo(2);
    }

    @Test
    void capAndDecisionsWithoutHints() {
        MatchResult many = result(ReuseDecision.SUGGESTION, form("a", PERMITTED), form("b", PERMITTED),
                form("c", PERMITTED), form("d", PERMITTED));
        assertThat(HintSelection.select(many, e -> true).texts()).containsExactly("a", "b", "c");
        for (ReuseDecision decision : List.of(ReuseDecision.CONFLICT, ReuseDecision.NO_MATCH,
                ReuseDecision.REUSABLE, ReuseDecision.QUARANTINED)) {
            assertThat(HintSelection.select(result(decision, form("a", PERMITTED)), e -> true))
                    .isEqualTo(HintSelection.Hints.NONE);
        }
    }

    private static DispatchEligibility.Values values(String local, String translation, String verification) {
        return new DispatchEligibility.Values(local, translation, verification);
    }

    private static String blocked(String reason) {
        return DispatchEligibility.blocked(reason);
    }

    @Test
    void everyRowOfTheEligibilityTable() {
        String notPermitted = blocked(DispatchEligibility.EXTERNAL_PROCESSING_NOT_PERMITTED);
        assertThat(DispatchEligibility.of(Route.PROVIDER, false, true, true))
                .isEqualTo(values(NOT_APPLICABLE, ELIGIBLE, ELIGIBLE));
        assertThat(DispatchEligibility.of(Route.PROVIDER, false, false, true))
                .isEqualTo(values(NOT_APPLICABLE, notPermitted, notPermitted));
        assertThat(DispatchEligibility.of(Route.MEMORY, false, true, true))
                .isEqualTo(values(ELIGIBLE, NOT_APPLICABLE, ELIGIBLE));
        assertThat(DispatchEligibility.of(Route.MEMORY, false, true, false)).isEqualTo(values(ELIGIBLE,
                NOT_APPLICABLE, blocked(DispatchEligibility.EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED)));
        assertThat(DispatchEligibility.of(Route.MEMORY, false, false, true))
                .isEqualTo(values(ELIGIBLE, NOT_APPLICABLE, notPermitted));
        assertThat(DispatchEligibility.of(Route.MEMORY, true, true, true)).isEqualTo(values(ELIGIBLE,
                NOT_APPLICABLE, blocked(DispatchEligibility.REMOTE_VERIFICATION_DISABLED)));
        assertThat(DispatchEligibility.of(Route.UNMATCHED, true, true, true))
                .isEqualTo(values(NOT_APPLICABLE, NOT_APPLICABLE, NOT_APPLICABLE));
        assertThat(DispatchEligibility.reason(notPermitted))
                .isEqualTo(DispatchEligibility.EXTERNAL_PROCESSING_NOT_PERMITTED);
        assertThat(DispatchEligibility.reason(ELIGIBLE)).isNull();
    }

    @Test
    void planLevelDispatchability() {
        assertThat(DispatchEligibility.plan(3, 3)).isEqualTo(new DispatchEligibility.Plan(true, null));
        assertThat(DispatchEligibility.plan(3, 2)).isEqualTo(new DispatchEligibility.Plan(false,
                DispatchEligibility.EXTERNAL_PROCESSING_NOT_PERMITTED));
        assertThat(DispatchEligibility.plan(0, 0)).as("memory-only plans and plans without provider items")
                .isEqualTo(new DispatchEligibility.Plan(false, DispatchEligibility.NO_PROVIDER_ITEMS));
    }
}
