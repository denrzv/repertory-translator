package com.github.denrzv.repertorytranslator.application.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceRule;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Decisions survive evidence rule changes (design D4), with a test-only rule. */
class EvidenceRuleChangeTest {

    private static final String MEM_A = "mem-a";

    @TempDir
    Path workspace;

    /** A test-only rule version that flags {@code NO_CYRILLIC} only for the target {@code flagged}. */
    private record TestRule(String flagged) implements EvidenceRule {

        @Override
        public String version() {
            return "test-rule-v2";
        }

        @Override
        public Set<EvidenceFlag> assess(String sourceText, String targetText, boolean quarantined) {
            return targetText.equals(flagged) ? EnumSet.of(EvidenceFlag.NO_CYRILLIC)
                    : EnumSet.noneOf(EvidenceFlag.class);
        }
    }

    private BuildResult build(EvidenceRule rule) {
        return TestMemory.build(MEM_A, null, false, workspace, rule);
    }

    private String evidenceOf(String rowKey) throws SQLException {
        return TestImports.rows(workspace, "SELECT evidence_id FROM memory_evidence WHERE row_key = '" + rowKey
                + "'").getFirst();
    }

    @Test
    void rejectionIsKeptAfterARuleChange() throws SQLException {
        TestMemory.importMemoryFixture(MEM_A, workspace);
        build(new EvidenceFlagger());
        String id = evidenceOf("snr");
        TestMemory.decide(DecisionKind.REJECT, id, "wrong polarity", false, workspace);
        List<String> evidence = TestImports.rows(workspace, "SELECT * FROM memory_evidence ORDER BY evidence_id");

        BuildResult rebuilt = build(new TestRule("none"));

        assertThat(rebuilt.counts().added()).isZero();
        assertThat(rebuilt.published()).isTrue();
        assertThat(TestImports.rows(workspace, "SELECT * FROM memory_evidence ORDER BY evidence_id"))
                .isEqualTo(evidence);
        assertThat(TestImports.rows(workspace, "SELECT evidence_rule || '|' || seq FROM memory_evidence_assessment"
                + " WHERE evidence_id = '" + id + "' ORDER BY seq"))
                .containsExactly("tm-evidence-v1|1", "test-rule-v2|2");
        assertThat(TestMemory.status(workspace).byStatus()).containsEntry("REJECTED", 1L);
        assertThat(TestMemory.lookup(MEM_A, workspace).row("smr").result().decision())
                .isEqualTo(ReuseDecision.NO_MATCH);
    }

    @Test
    void aNewRuleFlagsFromItsRevisionOn() {
        TestMemory.importMemoryFixture(MEM_A, workspace);
        long first = build(new EvidenceFlagger()).revision();
        BuildResult reassessed = build(new TestRule("беспокойный"));

        assertThat(reassessed.revision()).isEqualTo(first + 1);
        assertThat(reassessed.counts().reassessed()).isEqualTo(reassessed.counts().present());
        assertThat(TestImports.rowsUnchecked(workspace, "SELECT kind FROM memory_revision ORDER BY revision_id"))
                .containsExactly("BUILD", "BUILD");
        TestMemory.Lookup now = TestMemory.lookup(MEM_A, workspace);
        assertThat(now.row("smr").result().decision()).isEqualTo(ReuseDecision.NO_MATCH);
        assertThat(now.row("smr").result().excluded()).isEqualTo(1);
        TestMemory.Lookup before = TestMemory.lookup(new LookupRequest(MEM_A, null, first, false, false, List.of(),
                workspace));
        assertThat(before.row("smr").result().decision()).isEqualTo(ReuseDecision.HINT);

        BuildResult repeated = build(new TestRule("беспокойный"));
        assertThat(repeated.published()).isFalse();
        assertThat(repeated.revision()).isEqualTo(reassessed.revision());
    }

    @Test
    void theRuleVersionDoesNotChangeEvidenceIds() throws SQLException {
        TestMemory.importMemoryFixture(MEM_A, workspace);
        build(new EvidenceFlagger());
        List<String> ids = TestImports.rows(workspace, "SELECT evidence_id FROM memory_evidence ORDER BY 1");
        build(new TestRule("none"));
        assertThat(TestImports.rows(workspace, "SELECT evidence_id FROM memory_evidence ORDER BY 1")).isEqualTo(ids);
    }
}
