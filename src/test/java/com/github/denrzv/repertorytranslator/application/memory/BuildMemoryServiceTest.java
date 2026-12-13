package com.github.denrzv.repertorytranslator.application.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.support.SynthesisFixture;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuildMemoryServiceTest {

    static final String SYNTHESIS = "synthesis-fixture";
    private static final String EVIDENCE_ROWS = "SELECT CAST(native_id AS TEXT) FROM memory_evidence ORDER BY native_id";
    private static final String ALL_MEMORY = "SELECT * FROM memory_evidence ORDER BY evidence_id";

    @TempDir
    Path directory;

    /** Imports the memory variant of the Synthesis fixture and returns the workspace. */
    static Path synthesisWorkspace(Path directory) throws IOException {
        return TestMemory.synthesisWorkspace(directory);
    }

    @Test
    void buildsTheDefaultScopeOfOneSnapshot() throws IOException, SQLException {
        Path workspace = synthesisWorkspace(directory);

        BuildResult result = TestMemory.build(SYNTHESIS, workspace);

        assertThat(result.published()).isTrue();
        assertThat(result.revision()).isEqualTo(1);
        assertThat(result.scope()).isEqualTo(WorkingScope.DEFAULT);
        assertThat(result.rule()).isEqualTo("tm-evidence-v1");
        assertThat(TestImports.rows(workspace, "SELECT DISTINCT source_scope FROM memory_evidence"))
                .containsExactly("MAIN");
        assertThat(TestImports.rows(workspace, EVIDENCE_ROWS)).contains("500", "501", "502", "503", "504", "505",
                "507").doesNotContain("506", "101", "4302", "508");
        long evidence = TestImports.rows(workspace, EVIDENCE_ROWS).size();
        assertThat(result.counts().added()).isEqualTo(evidence);
        assertThat(result.counts().present()).isZero();
        assertThat(result.counts().skipped()).as("unlabeled and blank rows of the default scope").isPositive();
        assertThat(result.counts().byClass().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(evidence);
        assertThat(result.counts().byClass()).containsKeys(UpstreamClass.PATH, UpstreamClass.PARENT_TEXT,
                UpstreamClass.TEXT, UpstreamClass.MISSING);
    }

    @Test
    void allScopesIncludeOtherChaptersWithTheirScopes() throws IOException, SQLException {
        Path workspace = synthesisWorkspace(directory);

        BuildResult result = TestMemory.build(SYNTHESIS, null, true, workspace,
                new com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger());

        assertThat(result.scope()).isEqualTo(WorkingScope.ALL_SCOPES);
        assertThat(TestImports.rows(workspace, "SELECT native_id || '|' || source_scope FROM memory_evidence"
                + " WHERE native_id IN (101, 4302, 500)")).containsExactlyInAnyOrder("101|CHAPTER:1",
                        "4302|CHAPTER:43", "500|MAIN");
    }

    @Test
    void negativeSourceRowidsAreBuiltAndLookedUpInSourceOrder() throws IOException, SQLException {
        Path input = SynthesisFixture.base().patch("negative-rowid")
                .buildIn(Files.createDirectories(directory.resolve("data")));
        Path workspace = directory.resolve("ws");
        TestImports.importFile("synthesis", SYNTHESIS, input, workspace);

        TestMemory.build(SYNTHESIS, workspace);

        String minRow = "r" + Long.MIN_VALUE;
        assertThat(TestImports.rows(workspace, "SELECT row_key FROM memory_evidence WHERE native_id IN (600, 601, 602)"
                + " ORDER BY native_id")).containsExactly(minRow, "r-2", "r-1");
        List<String> looked = TestMemory.lookupAll(SYNTHESIS, workspace).rows().stream()
                .map(LookupRow::rowKey).toList();
        assertThat(looked).containsSubsequence(minRow, "r-2", "r-1", "r2");
        assertThat(looked.getFirst()).isEqualTo(minRow);
    }

    @Test
    void blankLabelIsSkipped() throws IOException, SQLException {
        Path workspace = synthesisWorkspace(directory);
        TestMemory.build(SYNTHESIS, workspace);
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM memory_evidence WHERE native_id = 506"))
                .containsExactly("0");
    }

    @Test
    void evidenceKeepsVerbatimValuesProvenanceAndQuality() throws IOException, SQLException {
        Path workspace = synthesisWorkspace(directory);
        TestMemory.build(SYNTHESIS, workspace);

        assertThat(TestImports.rows(workspace, "SELECT target_text || '|' || upstream_tag || '|' || quality || '|'"
                + " || origin || '|' || identity_version || '|' || source_language || '|' || target_language || '|'"
                + " || path_kind || '|' || context_json || '|' || typeof(native_id) FROM memory_evidence"
                + " WHERE native_id = 502")).containsExactly("  Сон, беспокойный|7.0 parent+text|IMPORTED_UNVERIFIED"
                        + "|SUPPLIED_LABEL|tm-evidence-id-v1|en|ru|RESOLVED|[\"Sleep\",\"night\"]|integer");
        assertThat(TestImports.rows(workspace, "SELECT DISTINCT quality FROM memory_evidence"))
                .containsExactly("IMPORTED_UNVERIFIED");
    }

    @Test
    void automaticFlagsAreAssessedUnderTheRuleVersion() throws IOException, SQLException {
        Path workspace = synthesisWorkspace(directory);
        BuildResult result = TestMemory.build(SYNTHESIS, workspace);

        assertThat(flags(workspace, "503")).containsExactly("tm-evidence-v1|[\"IDENTICAL_TO_SOURCE\",\"NO_CYRILLIC\"]");
        assertThat(flags(workspace, "504")).containsExactly("tm-evidence-v1|[\"MIXED_SCRIPT_WORD\"]");
        assertThat(flags(workspace, "505")).containsExactly("tm-evidence-v1|[]");
        assertThat(flags(workspace, "507")).containsExactly("tm-evidence-v1|[\"QUARANTINED_SOURCE\"]");
        assertThat(result.counts().flagged()).containsEntry(EvidenceFlag.MIXED_SCRIPT_WORD, 1L)
                .containsEntry(EvidenceFlag.IDENTICAL_TO_SOURCE, 1L);
        StatusReport status = TestMemory.status(workspace);
        assertThat(status.byStatus()).containsKeys("ACTIVE", "FLAGGED");
        result.counts().flagged().forEach((flag, count) ->
                assertThat(status.byFlag()).containsEntry(flag.name(), count));
        assertThat(status.byFlag().get("QUARANTINED_SOURCE")).isEqualTo(Long.parseLong(TestImports.rows(workspace,
                "SELECT count(*) FROM memory_evidence e JOIN source_rubric r ON r.row_key = e.row_key"
                        + " JOIN rubric_path p ON p.snapshot_id = r.snapshot_id AND p.row_key = r.row_key"
                        + " WHERE p.eligibility = 'QUARANTINED'").getFirst()));
    }

    @Test
    void repeatedBuildAddsNothingAndKeepsTheRevision() throws IOException, SQLException {
        Path workspace = synthesisWorkspace(directory);
        BuildResult first = TestMemory.build(SYNTHESIS, workspace);
        List<String> before = TestImports.rows(workspace, ALL_MEMORY);

        BuildResult second = TestMemory.build(SYNTHESIS, workspace);

        assertThat(second.published()).isFalse();
        assertThat(second.revision()).isEqualTo(first.revision());
        assertThat(second.counts().added()).isZero();
        assertThat(second.counts().present()).isEqualTo(first.counts().added());
        assertThat(TestImports.rows(workspace, ALL_MEMORY)).isEqualTo(before);
        assertThat(TestImports.rows(workspace, "SELECT revision_id FROM memory_revision")).containsExactly("1");
    }

    @Test
    void secondSnapshotAddsItsOwnEvidence() throws IOException, SQLException {
        Path workspace = directory.resolve("ws");
        Path a = write("a.jsonl", "Сон");
        Path b = write("b.jsonl", "Сновидение");
        TestImports.importFile("jsonl", "demo", a, workspace);
        String refA = TestMemory.build("demo", workspace).snapshot().toString();
        List<String> before = TestImports.rows(workspace, ALL_MEMORY);
        TestImports.importFile("jsonl", "demo", b, workspace);

        assertThatThrownBy(() -> TestMemory.build("demo", workspace)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("several snapshots");
        BuildResult second = TestMemory.build("demo", otherRef(workspace, refA), false, workspace,
                new com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger());

        assertThat(second.counts().added()).isEqualTo(1);
        assertThat(TestImports.rows(workspace, "SELECT snapshot_ref FROM memory_evidence ORDER BY snapshot_ref"))
                .hasSize(2).contains(refA);
        assertThat(TestImports.rows(workspace, ALL_MEMORY)).containsAll(before);
    }

    @Test
    void ambiguousSnapshotWritesNothing() throws SQLException {
        Path workspace = directory.resolve("ws");
        TestImports.importFile("jsonl", "demo", write("a.jsonl", "Сон"), workspace);
        TestImports.importFile("jsonl", "demo", write("b.jsonl", "Сновидение"), workspace);

        assertThatThrownBy(() -> TestMemory.build("demo", workspace)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("demo:jsonl:1:");
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM memory_revision")).containsExactly("0");
    }

    @Test
    void missingWorkspaceIsNotCreated() {
        Path missing = directory.resolve("missing");
        assertThatThrownBy(() -> TestMemory.build("demo", missing)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("no workspace was found");
        assertThat(missing).doesNotExist();
    }

    @Test
    void reuseScopeFollowsCrossDatasetRights() throws SQLException {
        Path unknown = directory.resolve("unknown");
        TestMemory.importMemoryFixture("mem-a", unknown);
        TestMemory.build("mem-a", unknown);
        assertThat(TestImports.rows(unknown, "SELECT DISTINCT reuse_scope FROM memory_evidence"))
                .containsExactly("DATASET:mem-a");

        Path permitted = directory.resolve("permitted");
        TestMemory.importMemoryFixture("mem-a", permitted, "cross-dataset-reuse=permitted");
        TestMemory.build("mem-a", permitted);
        assertThat(TestImports.rows(permitted, "SELECT DISTINCT reuse_scope FROM memory_evidence"))
                .containsExactly("ANY_DATASET");
    }

    private Path write(String name, String label) {
        try {
            return Files.writeString(Files.createDirectories(directory.resolve("data")).resolve(name),
                    "{\"datasetId\": \"demo\", \"rowKey\": \"r1\", \"rubricId\": \"1\", \"structure\":"
                            + " \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\", \"sourceText\": \"Sleep\","
                            + " \"textRu\": \"" + label + "\"}\n");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static String otherRef(Path workspace, String ref) throws SQLException {
        return TestImports.rows(workspace, "SELECT snapshot_ref FROM dataset_snapshot WHERE snapshot_ref <> '"
                + ref + "'").getFirst();
    }

    private static List<String> flags(Path workspace, String nativeId) throws SQLException {
        return TestImports.rows(workspace, "SELECT a.evidence_rule || '|' || a.auto_flags_json"
                + " FROM memory_evidence_assessment a JOIN memory_evidence e USING (evidence_id)"
                + " WHERE e.native_id = " + nativeId);
    }
}
