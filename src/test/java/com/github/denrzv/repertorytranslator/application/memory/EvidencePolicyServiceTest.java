package com.github.denrzv.repertorytranslator.application.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.memory.EvidencePolicy;
import com.github.denrzv.repertorytranslator.domain.memory.PolicyCap;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvidencePolicyServiceTest {

    private static final String MEM_A = "mem-a";
    private static final String EVIDENCE = "SELECT * FROM memory_evidence ORDER BY evidence_id";

    @TempDir
    Path workspace;

    private void memA() {
        TestMemory.importMemoryFixture(MEM_A, workspace);
        TestMemory.build(MEM_A, workspace);
    }

    @Test
    void unspecifiedClassesKeepTheirCurrentCaps() {
        memA();
        PolicyVersion first = TestMemory.setPolicy(MEM_A, "trusted fixture", workspace, "missing=none");
        PolicyVersion second = TestMemory.setPolicy(MEM_A, "test", workspace, "text=suggestion");

        assertThat(first.version()).isEqualTo(1);
        assertThat(first.policy()).isEqualTo(EvidencePolicy.DEFAULT.with(java.util.Map.of(UpstreamClass.MISSING,
                PolicyCap.NONE)));
        assertThat(second.version()).isEqualTo(2);
        assertThat(second.policy().cap(UpstreamClass.TEXT)).isEqualTo(PolicyCap.SUGGESTION);
        assertThat(second.policy().cap(UpstreamClass.MISSING)).isEqualTo(PolicyCap.NONE);
        assertThat(second.policy().cap(UpstreamClass.PATH)).isEqualTo(PolicyCap.NONE);
        List<PolicyVersion> listed = new EvidencePolicyService(TestMemory.mutation(), TestMemory.STORAGE)
                .list(workspace);
        assertThat(listed).extracting(PolicyVersion::version).containsExactly(1, 2);
        assertThat(listed).extracting(PolicyVersion::reason).containsExactly("trusted fixture", "test");
    }

    @Test
    void invalidOptionsAreRejected() {
        memA();
        assertThatThrownBy(() -> TestMemory.setPolicy(MEM_A, "x", workspace, "path=always"))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("always");
        assertThatThrownBy(() -> TestMemory.setPolicy(MEM_A, "x", workspace))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("--cap");
        assertThatThrownBy(() -> TestMemory.setPolicy(MEM_A, " ", workspace, "text=hint"))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("--reason");
    }

    @Test
    void relaxingACapNeedsNoRebuildAndChangesNoEvidence() throws SQLException {
        memA();
        assertThat(TestMemory.lookup(MEM_A, workspace).row("spb2").result().decision())
                .isEqualTo(ReuseDecision.SUGGESTION);
        List<String> evidence = TestImports.rows(workspace, EVIDENCE);
        List<String> assessments = TestImports.rows(workspace, "SELECT * FROM memory_evidence_assessment");

        TestMemory.setPolicy(MEM_A, "relax after review", workspace, "parent_text=none");

        assertThat(TestMemory.lookup(MEM_A, workspace).row("spb2").result().decision())
                .isEqualTo(ReuseDecision.REUSABLE);
        assertThat(TestImports.rows(workspace, EVIDENCE)).isEqualTo(evidence);
        assertThat(TestImports.rows(workspace, "SELECT * FROM memory_evidence_assessment")).isEqualTo(assessments);
        assertThat(TestImports.rows(workspace, "SELECT kind FROM memory_revision ORDER BY revision_id"))
                .containsExactly("BUILD", "POLICY");
    }
}
