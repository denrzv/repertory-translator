package com.github.denrzv.repertorytranslator.domain.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Paths list the ancestors and then the row's own label as the last element. */
class MatchResolverTest {

    private static final DatasetId A = new DatasetId("a");
    private static final DatasetId B = new DatasetId("b");
    private static final String EN = "en";
    private static final String PATH_TAG = "7.0 path";
    private static final String TEXT_TAG = "7.0 text";
    private static final String NIGHT = "ночью";
    private static final String NIGHT_NOUN = "ночь";
    private static final List<String> SLEEP_NIGHT = List.of("Sleep", "night");
    /** Same parent and label as SLEEP_NIGHT under another root: matches at PARENT only. */
    private static final List<String> PARENT_ONLY = List.of("Other", "Sleep", "night");
    /** Same label under another parent: matches at TEXT only. */
    private static final List<String> TEXT_ONLY = List.of("Head", "night");
    private static final List<String> CP_TARGET = List.of("Sleep", "z", "p", "night");

    private final MatchResolver defaults = new MatchResolver(d -> EvidencePolicy.DEFAULT);
    private int sequence;

    @Test
    void unambiguousExactPathIsReusable() {
        MatchResult result = defaults.resolve(target(SLEEP_NIGHT), List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG)));
        assertThat(result.decision()).isEqualTo(ReuseDecision.REUSABLE);
        assertThat(result.tier()).isEqualTo(KeyKind.EXACT_PATH);
        assertThat(result.cappedByPolicy()).isFalse();
    }

    @Test
    void severalFormsConflictAtContextTiers() {
        assertThat(defaults.resolve(target(SLEEP_NIGHT), List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG),
                evidence(SLEEP_NIGHT, NIGHT_NOUN, PATH_TAG))).decision()).isEqualTo(ReuseDecision.CONFLICT);
        assertThat(defaults.resolve(target(CP_TARGET), List.of(evidence(List.of("Sleep", "x", "p", "night"), NIGHT,
                PATH_TAG), evidence(List.of("Sleep", "y", "p", "night"), NIGHT_NOUN, TEXT_TAG))))
                .extracting(MatchResult::decision, MatchResult::tier)
                .containsExactly(ReuseDecision.CONFLICT, KeyKind.CHAPTER_PARENT);
        assertThat(defaults.resolve(target(PARENT_ONLY), List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG),
                evidence(SLEEP_NIGHT, NIGHT_NOUN, PATH_TAG))))
                .extracting(MatchResult::decision, MatchResult::tier)
                .containsExactly(ReuseDecision.CONFLICT, KeyKind.PARENT);
    }

    @Test
    void severalFormsAtTextTierAreHint() {
        MatchResult text = defaults.resolve(target(TEXT_ONLY), List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG),
                evidence(List.of("x", "night"), NIGHT, PATH_TAG), evidence(List.of("y", "night"), NIGHT, PATH_TAG),
                evidence(List.of("z", "night"), NIGHT_NOUN, PATH_TAG)));
        assertThat(text.decision()).isEqualTo(ReuseDecision.HINT);
        assertThat(text.tier()).isEqualTo(KeyKind.TEXT);
        assertThat(text.forms()).extracting(MatchForm::text).containsExactly(NIGHT, NIGHT_NOUN);
        assertThat(text.forms()).extracting(MatchForm::support).containsExactly(3, 1);
    }

    @Test
    void parentOnlyMatchIsSuggestion() {
        MatchResult result = defaults.resolve(target(PARENT_ONLY), List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG)));
        assertThat(result.decision()).isEqualTo(ReuseDecision.SUGGESTION);
        assertThat(result.tier()).isEqualTo(KeyKind.PARENT);
    }

    @Test
    void sameLabelUnderDifferentParentIsTextHint() {
        MatchResult result = defaults.resolve(target(TEXT_ONLY), List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG)));
        assertThat(result.decision()).isEqualTo(ReuseDecision.HINT);
        assertThat(result.tier()).isEqualTo(KeyKind.TEXT);
    }

    @Test
    void weakUpstreamEvidenceIsCapped() {
        MatchResult text = defaults.resolve(target(SLEEP_NIGHT), List.of(evidence(SLEEP_NIGHT, NIGHT, TEXT_TAG)));
        assertThat(text.decision()).isEqualTo(ReuseDecision.HINT);
        assertThat(text.tier()).isEqualTo(KeyKind.EXACT_PATH);
        assertThat(text.cappedByPolicy()).isTrue();
        assertThat(defaults.resolve(target(SLEEP_NIGHT), List.of(evidence(SLEEP_NIGHT, NIGHT, "7.0 parent+text")))
                .decision()).isEqualTo(ReuseDecision.SUGGESTION);
        MatchResult mixed = defaults.resolve(target(SLEEP_NIGHT),
                List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG), evidence(SLEEP_NIGHT, NIGHT, TEXT_TAG)));
        assertThat(mixed.decision()).isEqualTo(ReuseDecision.REUSABLE);
        assertThat(mixed.forms().getFirst().supportByClass())
                .isEqualTo(Map.of(UpstreamClass.PATH, 1, UpstreamClass.TEXT, 1));
        assertThat(defaults.resolve(target(SLEEP_NIGHT), List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG),
                evidence(SLEEP_NIGHT, NIGHT_NOUN, TEXT_TAG))).decision()).isEqualTo(ReuseDecision.CONFLICT);
    }

    @Test
    void trustedUntaggedEvidenceWithDatasetPolicy() {
        MatchEvidence untagged = evidence(SLEEP_NIGHT, NIGHT, null);
        assertThat(defaults.resolve(target(SLEEP_NIGHT), List.of(untagged)).decision())
                .isEqualTo(ReuseDecision.HINT);
        EvidencePolicy trusted = EvidencePolicy.DEFAULT.with(Map.of(UpstreamClass.MISSING, PolicyCap.NONE));
        MatchResolver resolver = new MatchResolver(d -> d.equals(A) ? trusted : EvidencePolicy.DEFAULT);
        assertThat(resolver.resolve(target(SLEEP_NIGHT), List.of(untagged)).decision())
                .isEqualTo(ReuseDecision.REUSABLE);
    }

    @Test
    void policyOfTheOwningDatasetApplies() {
        MatchEvidence untagged = scoped(evidence(SLEEP_NIGHT, NIGHT, null), ReuseScope.ANY_DATASET);
        EvidencePolicy trusted = EvidencePolicy.DEFAULT.with(Map.of(UpstreamClass.MISSING, PolicyCap.NONE));
        MatchResolver resolver = new MatchResolver(d -> d.equals(B) ? trusted : EvidencePolicy.DEFAULT);
        MatchTarget inB = new MatchTarget(B, source("t"), false, keys(SLEEP_NIGHT));
        assertThat(resolver.resolve(inB, List.of(untagged)).decision()).isEqualTo(ReuseDecision.HINT);
    }

    @Test
    void agreementRule() {
        List<MatchEvidence> agreeing = List.of(evidence(List.of("Sleep", "x", "p", "night"), NIGHT, PATH_TAG),
                evidence(List.of("Sleep", "y", "p", "night"), NIGHT, PATH_TAG));
        assertThat(defaults.resolve(target(CP_TARGET), agreeing))
                .extracting(MatchResult::decision, MatchResult::tier)
                .containsExactly(ReuseDecision.REUSABLE, KeyKind.CHAPTER_PARENT);
        assertThat(defaults.resolve(target(CP_TARGET), agreeing.subList(0, 1)).decision())
                .isEqualTo(ReuseDecision.SUGGESTION);
        List<MatchEvidence> withRejected = new ArrayList<>(agreeing);
        withRejected.add(status(evidence(List.of("Sleep", "w", "p", "night"), NIGHT, PATH_TAG),
                EvidenceStatus.REJECTED));
        MatchResult blocked = defaults.resolve(target(CP_TARGET), withRejected);
        assertThat(blocked.decision()).isEqualTo(ReuseDecision.SUGGESTION);
        assertThat(blocked.excluded()).isEqualTo(1);
        List<MatchEvidence> weak = List.of(evidence(List.of("Sleep", "x", "p", "night"), NIGHT, PATH_TAG),
                evidence(List.of("Sleep", "y", "p", "night"), NIGHT, TEXT_TAG));
        assertThat(defaults.resolve(target(CP_TARGET), weak).decision())
                .as("agree-v1 counts only uncapped support").isEqualTo(ReuseDecision.SUGGESTION);
    }

    @Test
    void repeatedSnapshotsDoNotInflateSupport() {
        MatchResult result = defaults.resolve(target(SLEEP_NIGHT),
                List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG), evidence(SLEEP_NIGHT, NIGHT, PATH_TAG)));
        assertThat(result.forms().getFirst().support()).isEqualTo(1);
        assertThat(result.dependencies()).hasSize(2);
    }

    @Test
    void evidenceWithoutExactPathCountsItsId() {
        List<MatchEvidence> candidates = List.of(other(A, PathKind.FLAT), other(B, PathKind.FLAT),
                other(A, PathKind.UNRESOLVED), other(A, PathKind.UNRESOLVED));
        MatchResult result = defaults.resolve(target(List.of("Sleep", "restless")), candidates);
        assertThat(result.tier()).isEqualTo(KeyKind.TEXT);
        assertThat(result.forms().getFirst().support())
                .as("two flat rows share one exact path; each unresolved row counts alone").isEqualTo(3);
    }

    @Test
    void restrictionsAreNeverOverriddenByPolicy() {
        Map<UpstreamClass, PolicyCap> none = new java.util.EnumMap<>(UpstreamClass.class);
        for (UpstreamClass c : UpstreamClass.values()) {
            none.put(c, PolicyCap.NONE);
        }
        EvidencePolicy all = new EvidencePolicy(none);
        MatchResolver resolver = new MatchResolver(d -> all);
        MatchEvidence outOfScope = scoped(evidence(SLEEP_NIGHT, NIGHT, TEXT_TAG), ReuseScope.only(B));
        assertThat(resolver.resolve(target(SLEEP_NIGHT), List.of(outOfScope)).decision())
                .isEqualTo(ReuseDecision.NO_MATCH);
        MatchResult rejected = resolver.resolve(target(SLEEP_NIGHT),
                List.of(status(evidence(SLEEP_NIGHT, NIGHT, TEXT_TAG), EvidenceStatus.REJECTED)));
        assertThat(rejected.decision()).isEqualTo(ReuseDecision.NO_MATCH);
        assertThat(rejected.excluded()).isEqualTo(1);
        MatchTarget quarantined = new MatchTarget(A, source("t"), true, keys(SLEEP_NIGHT));
        assertThat(resolver.resolve(quarantined, List.of(evidence(SLEEP_NIGHT, NIGHT, PATH_TAG))).decision())
                .isEqualTo(ReuseDecision.QUARANTINED);
        assertThat(resolver.resolve(target(TEXT_ONLY), List.of(evidence(SLEEP_NIGHT, NIGHT, TEXT_TAG))).decision())
                .isEqualTo(ReuseDecision.HINT);
        assertThat(resolver.resolve(target(SLEEP_NIGHT), List.of(evidence(SLEEP_NIGHT, NIGHT, TEXT_TAG),
                evidence(SLEEP_NIGHT, NIGHT_NOUN, TEXT_TAG))).decision()).isEqualTo(ReuseDecision.CONFLICT);
    }

    @Test
    void languagesAndSelfAreExcluded() {
        MatchEvidence de = new MatchEvidence("e-de", A, new MatchEvidence.Source("s", "x", "de", "ru"), NIGHT,
                PATH_TAG, ReuseScope.ANY_DATASET, EvidenceStatus.ACTIVE,
                ContextKeys.of("de", PathKind.RESOLVED, List.of("Sleep"), "night"));
        assertThat(defaults.resolve(target(SLEEP_NIGHT), List.of(de)).decision()).isEqualTo(ReuseDecision.NO_MATCH);
        MatchEvidence own = new MatchEvidence("e-own", A, source("t"), NIGHT, PATH_TAG, ReuseScope.only(A),
                EvidenceStatus.ACTIVE, keys(SLEEP_NIGHT));
        assertThat(defaults.resolve(target(SLEEP_NIGHT), List.of(own)).decision())
                .isEqualTo(ReuseDecision.NO_MATCH);
    }

    @Test
    void codePointOrderBreaksSupportTies() {
        MatchResult result = defaults.resolve(target(List.of("q", "night")), List.of(
                evidence(List.of("a", "night"), "𝔄", PATH_TAG),
                evidence(List.of("b", "night"), "￿", PATH_TAG)));
        assertThat(result.forms()).extracting(MatchForm::text).containsExactly("￿", "𝔄");
    }

    private MatchEvidence evidence(List<String> path, String target, String tag) {
        sequence++;
        return new MatchEvidence(String.format("e%03d", sequence), A,
                new MatchEvidence.Source("s" + sequence, "r" + sequence, EN, "ru"), target, tag, ReuseScope.only(A),
                EvidenceStatus.ACTIVE, keys(path));
    }

    /** Evidence for a flat or unresolved row labelled "restless", reusable anywhere. */
    private MatchEvidence other(DatasetId dataset, PathKind kind) {
        sequence++;
        return new MatchEvidence(String.format("e%03d", sequence), dataset,
                new MatchEvidence.Source("s" + sequence, "r" + sequence, EN, "ru"), NIGHT, PATH_TAG,
                ReuseScope.ANY_DATASET, EvidenceStatus.ACTIVE, ContextKeys.of(EN, kind, List.of(), "restless"));
    }

    private static MatchEvidence scoped(MatchEvidence e, ReuseScope scope) {
        return new MatchEvidence(e.evidenceId(), e.dataset(), e.source(), e.targetText(), e.upstreamTag(), scope,
                e.status(), e.keys());
    }

    private static MatchEvidence status(MatchEvidence e, EvidenceStatus status) {
        return new MatchEvidence(e.evidenceId(), e.dataset(), e.source(), e.targetText(), e.upstreamTag(), e.scope(),
                status, e.keys());
    }

    private static MatchTarget target(List<String> path) {
        return new MatchTarget(A, source("t"), false, keys(path));
    }

    private static MatchEvidence.Source source(String row) {
        return new MatchEvidence.Source("target-snapshot", row, EN, "ru");
    }

    private static ContextKeys keys(List<String> path) {
        return ContextKeys.of(EN, PathKind.RESOLVED, path.subList(0, path.size() - 1), path.getLast());
    }
}
