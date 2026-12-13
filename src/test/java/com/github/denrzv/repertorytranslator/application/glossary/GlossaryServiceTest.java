package com.github.denrzv.repertorytranslator.application.glossary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.memory.LookupRow;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GlossaryServiceTest {

    private static final String DATASET = "gl";
    private static final String STITCHING_PAIN = "stitching pain";
    private static final String TARGET = "колющая боль";

    @TempDir
    Path directory;

    private Path workspace;
    private final GlossaryService glossary = new GlossaryService(TestMemory.mutation(), TestMemory.STORAGE);
    private final GlossaryCandidateService candidates = new GlossaryCandidateService(TestMemory.STORAGE,
            TestMemory.STORAGE);

    @BeforeEach
    void importAndBuild() throws IOException {
        StringBuilder rows = new StringBuilder();
        rows.append(row("r1", "1", null, STITCHING_PAIN, TARGET));
        rows.append(row("r2", "2", null, "Stitching pain, night", "колющая боль ночью"));
        rows.append(row("r3", "3", null, "Stitching  pain", null));
        rows.append(row("r4", "4", null, "pain", null));
        for (int i = 5; i < 8; i++) {
            rows.append(row("r" + i, String.valueOf(i), null, "worse from motion", null));
            rows.append(row("q" + i, String.valueOf(i + 100), "404", "orphan term", null));
        }
        Path input = Files.writeString(Files.createDirectories(directory.resolve("data")).resolve("gl.jsonl"),
                rows.toString());
        workspace = directory.resolve("ws");
        TestImports.importFile("jsonl", DATASET, input, workspace);
        TestMemory.build(DATASET, workspace);
    }

    @Test
    void candidatesAreReadOnlyAndUseWholeLabelEvidence() throws IOException {
        byte[] before = Files.readAllBytes(workspace.resolve("workspace.sqlite"));

        CandidateReport report = report(2);

        assertThat(Files.readAllBytes(workspace.resolve("workspace.sqlite"))).isEqualTo(before);
        assertThat(glossary.list(null, workspace).active()).isEmpty();
        assertThat(report.rule()).isEqualTo("gloss-cand-v1");
        assertThat(report.stopWords()).isEqualTo("en");
        assertThat(report.revision()).isEqualTo(1);
        CandidateReport.Candidate stitching = candidate(report, STITCHING_PAIN);
        assertThat(stitching.frequency()).isEqualTo(3);
        assertThat(stitching.gapFrequency()).isEqualTo(1);
        assertThat(stitching.forms()).singleElement().satisfies(f -> {
            assertThat(f.text()).isEqualTo(TARGET);
            assertThat(f.support()).isEqualTo(1);
            assertThat(f.supportByClass()).isEqualTo(Map.of(UpstreamClass.MISSING, 1));
        });
        assertThat(stitching.containingEvidence()).isEqualTo(2);
        assertThat(report.candidates()).extracting(CandidateReport.Candidate::term).doesNotContain("orphan term",
                "orphan", "from motion").contains("worse from motion");
        assertThat(report.candidates().getFirst().gapFrequency()).isEqualTo(3);
        assertThat(report(2)).isEqualTo(report);
    }

    @Test
    void rejectedEvidenceIsNotOffered() throws SQLException {
        String id = TestImports.rows(workspace, "SELECT evidence_id FROM memory_evidence WHERE row_key = 'r1'")
                .getFirst();
        TestMemory.decide(DecisionKind.REJECT, id, "wrong", false, workspace);
        assertThat(candidate(report(2), STITCHING_PAIN).forms()).isEmpty();
    }

    @Test
    void approveRetireAndListHistory() throws SQLException {
        List<String> evidence = TestImports.rows(workspace, "SELECT * FROM memory_evidence");

        GlossaryEntry entry = approve(STITCHING_PAIN, TARGET, null, null);

        assertThat(entry.entryId()).isEqualTo("g1");
        assertThat(entry.approvedInVersion()).isEqualTo(1);
        assertThat(TestImports.rows(workspace, "SELECT * FROM memory_evidence")).isEqualTo(evidence);
        assertThat(candidate(report(2), STITCHING_PAIN).approved()).isTrue();
        assertThatThrownBy(() -> approve("Stitching  Pain", "колющие боли", null, null))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("g1").hasMessageContaining("retire");

        assertThat(glossary.retire("g1", "superseded", workspace)).isEqualTo(2);

        assertThat(glossary.list(1, workspace).active()).extracting(GlossaryEntry::entryId).containsExactly("g1");
        assertThat(glossary.list(null, workspace).active()).isEmpty();
        assertThat(glossary.list(null, workspace).version()).isEqualTo(2);
        assertThatThrownBy(() -> glossary.retire("g1", "again", workspace)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("already retired");
        assertThatThrownBy(() -> glossary.retire("g9", "x", workspace)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("unknown glossary entry g9");
        assertThatThrownBy(() -> glossary.list(3, workspace)).isInstanceOf(InvalidRequest.class);
        assertThat(approve(STITCHING_PAIN, "колющие боли", null, null).entryId()).isEqualTo("g3");
    }

    @Test
    void contextScopedEntriesAreDistinct() {
        GlossaryEntry scoped = approve("drawing", "тянущая", DATASET, "Back");
        assertThat(scoped.dataset()).isEqualTo(DATASET);
        assertThat(scoped.chapterContext()).isEqualTo("Back");
        assertThat(approve("drawing", "тянущий", null, null).entryId()).isEqualTo("g2");
        assertThat(approve("drawing", "тянущее", DATASET, "Head").entryId()).isEqualTo("g3");
    }

    @Test
    void approvedTermIsNotMemoryEvidence() throws SQLException {
        approve(STITCHING_PAIN, TARGET, null, null);
        TestMemory.decide(DecisionKind.REJECT, TestImports.rows(workspace,
                "SELECT evidence_id FROM memory_evidence WHERE row_key = 'r1'").getFirst(), "x", false, workspace);
        LookupRow row = TestMemory.lookup(DATASET, workspace).row("r3");
        assertThat(row.result().decision()).isEqualTo(ReuseDecision.NO_MATCH);
        assertThat(TestImports.rows(workspace, "SELECT name FROM sqlite_schema WHERE type = 'table'"
                + " AND name LIKE '%cache%'")).isEmpty();
    }

    private GlossaryEntry approve(String source, String target, String dataset, String context) {
        return glossary.approve(new GlossaryService.ApproveRequest("en", "ru", source, target, dataset, context,
                null, workspace));
    }

    private CandidateReport report(int minFrequency) {
        return candidates.candidates(new CandidateRequest(DATASET, null, false, minFrequency, 3, 200, workspace));
    }

    private static CandidateReport.Candidate candidate(CandidateReport report, String term) {
        return report.candidates().stream().filter(c -> c.term().equals(term)).findFirst().orElseThrow();
    }

    private static String row(String key, String id, String parent, String text, String label) {
        return "{\"datasetId\": \"gl\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\", \"parentId\": "
                + (parent == null ? "null" : "\"" + parent + "\"") + ", \"structure\": \"EXPLICIT_PARENT\","
                + " \"sourceLanguage\": \"en\", \"sourceText\": \"" + text + "\""
                + (label == null ? "" : ", \"textRu\": \"" + label + "\"") + "}\n";
    }
}
