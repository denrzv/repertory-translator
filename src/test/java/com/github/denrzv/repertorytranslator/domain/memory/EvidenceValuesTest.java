package com.github.denrzv.repertorytranslator.domain.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EvidenceValuesTest {

    static final String GOLDEN_REF = "demo:jsonl:1:" + "0".repeat(64);
    /** The documented golden evidence ID (docs/translation-memory.md). */
    static final String GOLDEN_ID = "e1c9849f14e5fce6838d9bd84f4269cc51e2ce3087c5172b73ce73617bba8f4a";
    private static final DatasetId A = new DatasetId("a");
    private static final DatasetId B = new DatasetId("b");

    @Test
    void goldenEvidenceId() {
        assertThat(EvidenceId.of(Origin.SUPPLIED_LABEL, GOLDEN_REF, "r1", "сон")).isEqualTo(GOLDEN_ID);
    }

    @Test
    void everyIdentityFieldChangesTheId() {
        String golden = EvidenceId.of(Origin.SUPPLIED_LABEL, GOLDEN_REF, "r1", "сон");
        assertThat(EvidenceId.of(Origin.SUPPLIED_LABEL, "demo:jsonl:1:" + "1".repeat(64), "r1", "сон"))
                .isNotEqualTo(golden);
        assertThat(EvidenceId.of(Origin.SUPPLIED_LABEL, GOLDEN_REF, "r2", "сон")).isNotEqualTo(golden);
        assertThat(EvidenceId.of(Origin.SUPPLIED_LABEL, GOLDEN_REF, "r1", "сон ")).isNotEqualTo(golden);
        assertThat(EvidenceId.of(Origin.SUPPLIED_LABEL, GOLDEN_REF, "r1", "Café"))
                .as("only the NFC form differs")
                .isNotEqualTo(EvidenceId.of(Origin.SUPPLIED_LABEL, GOLDEN_REF, "r1", "Café"));
    }

    @Test
    void suppliedEvidenceDerivesIdAndScope() {
        Evidence.Location location = new Evidence.Location(A, GOLDEN_REF, "r1", new TypedValue.Int(1), "ALL");
        Evidence.Content content = new Evidence.Content("en", "ru", PathKind.RESOLVED, "Sleep", List.of(), "сон");
        Evidence evidence = Evidence.supplied(location, content, "7.0 path", Rights.DEFAULT);
        assertThat(evidence.evidenceId()).isEqualTo(GOLDEN_ID);
        assertThat(evidence.hasCanonicalId()).isTrue();
        assertThat(evidence.reuseScope()).isEqualTo(ReuseScope.only(A));
        assertThat(evidence.upstreamClass()).isEqualTo(UpstreamClass.PATH);
        assertThat(evidence.keys()).isEqualTo(ContextKeys.of("en", PathKind.RESOLVED, List.of(), "Sleep"));
    }

    @Test
    void scopeFromRights() {
        assertThat(ReuseScope.fromRights(A, RightsDecision.UNKNOWN)).isEqualTo(ReuseScope.only(A));
        assertThat(ReuseScope.fromRights(A, RightsDecision.DENIED)).isEqualTo(ReuseScope.only(A));
        assertThat(ReuseScope.fromRights(A, RightsDecision.PERMITTED)).isEqualTo(ReuseScope.ANY_DATASET);
        assertThat(ReuseScope.parse("DATASET:a")).hasToString("DATASET:a");
        assertThat(ReuseScope.parse("ANY_DATASET")).isEqualTo(ReuseScope.ANY_DATASET);
        assertThatThrownBy(() -> ReuseScope.parse("ANY")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void narrowingNeverBroadens() {
        assertThat(ReuseScope.ANY_DATASET.narrowTo(B)).contains(ReuseScope.only(B));
        assertThat(ReuseScope.only(A).narrowTo(B)).isEmpty();
        assertThat(ReuseScope.only(A).narrowTo(A)).contains(ReuseScope.only(A));
        assertThat(ReuseScope.only(A).notBroaderThan(ReuseScope.ANY_DATASET)).isTrue();
        assertThat(ReuseScope.ANY_DATASET.notBroaderThan(ReuseScope.only(A))).isFalse();
        assertThat(ReuseScope.only(B).notBroaderThan(ReuseScope.only(A))).isFalse();
    }

    @Test
    void scopeConsistentWithRights() {
        assertThat(ReuseScope.ANY_DATASET.allowedBy(A, RightsDecision.UNKNOWN)).isFalse();
        assertThat(ReuseScope.only(B).allowedBy(A, RightsDecision.DENIED)).isFalse();
        assertThat(ReuseScope.only(A).allowedBy(A, RightsDecision.DENIED)).isTrue();
        assertThat(ReuseScope.only(B).allowedBy(A, RightsDecision.PERMITTED)).isTrue();
        assertThat(ReuseScope.ANY_DATASET.allowedBy(A, RightsDecision.PERMITTED)).isTrue();
    }

    @Test
    void statusReplay() {
        Set<EvidenceFlag> none = EnumSet.noneOf(EvidenceFlag.class);
        assertThat(EvidenceStatus.steps(none, List.of(DecisionKind.REJECT, DecisionKind.FLAG, DecisionKind.CLEAR,
                DecisionKind.FLAG))).containsExactly(EvidenceStatus.REJECTED, EvidenceStatus.REJECTED,
                        EvidenceStatus.ACTIVE, EvidenceStatus.FLAGGED);
        assertThat(EvidenceStatus.replay(none, List.of())).isEqualTo(EvidenceStatus.ACTIVE);
        Set<EvidenceFlag> flagged = EnumSet.of(EvidenceFlag.NO_CYRILLIC);
        assertThat(EvidenceStatus.replay(flagged, List.of(DecisionKind.REJECT, DecisionKind.CLEAR)))
                .as("clearing does not remove automatic flags").isEqualTo(EvidenceStatus.FLAGGED);
        assertThat(EvidenceStatus.replay(flagged, List.of(DecisionKind.REJECT))).isEqualTo(EvidenceStatus.REJECTED);
    }

    @Test
    void upstreamClasses() {
        assertThat(UpstreamClass.classify("7.0 parent+text")).isEqualTo(UpstreamClass.PARENT_TEXT);
        assertThat(UpstreamClass.classify("PATH")).isEqualTo(UpstreamClass.PATH);
        assertThat(UpstreamClass.classify(" text ")).isEqualTo(UpstreamClass.TEXT);
        assertThat(UpstreamClass.classify("7.0 manual")).isEqualTo(UpstreamClass.UNRECOGNIZED);
        assertThat(UpstreamClass.classify(null)).isEqualTo(UpstreamClass.MISSING);
        assertThat(UpstreamClass.classify("  ")).isEqualTo(UpstreamClass.MISSING);
    }

    @Test
    void policyDefaultsAndMerging() {
        EvidencePolicy policy = EvidencePolicy.DEFAULT;
        assertThat(policy.cap(UpstreamClass.PATH)).isEqualTo(PolicyCap.NONE);
        assertThat(policy.cap(UpstreamClass.PARENT_TEXT)).isEqualTo(PolicyCap.SUGGESTION);
        assertThat(policy.cap(UpstreamClass.TEXT)).isEqualTo(PolicyCap.HINT);
        assertThat(policy.cap(UpstreamClass.UNRECOGNIZED)).isEqualTo(PolicyCap.HINT);
        assertThat(policy.cap(UpstreamClass.MISSING)).isEqualTo(PolicyCap.HINT);
        EvidencePolicy trusted = policy.with(EvidencePolicy.parseCaps(List.of("missing=none")));
        EvidencePolicy next = trusted.with(EvidencePolicy.parseCaps(List.of("text=suggestion")));
        assertThat(next.cap(UpstreamClass.MISSING)).isEqualTo(PolicyCap.NONE);
        assertThat(next.cap(UpstreamClass.TEXT)).isEqualTo(PolicyCap.SUGGESTION);
        assertThat(EvidencePolicy.parseCaps(List.of("parent+text=none")))
                .isEqualTo(Map.of(UpstreamClass.PARENT_TEXT, PolicyCap.NONE));
        assertThatThrownBy(() -> EvidencePolicy.parseCaps(List.of("path=always")))
                .hasMessageContaining("always");
        assertThatThrownBy(() -> EvidencePolicy.parseCaps(List.of("sometimes=none")))
                .hasMessageContaining("sometimes");
    }
}
