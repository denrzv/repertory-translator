package com.github.denrzv.repertorytranslator.application.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceStatus;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvidenceDecisionServiceTest {

    private static final String REASON = "wrong polarity";

    @TempDir
    Path directory;

    private Path workspace() {
        return directory.resolve("ws");
    }

    private String evidenceOf(String rowKey) throws SQLException {
        return TestImports.rows(workspace(), "SELECT evidence_id FROM memory_evidence WHERE row_key = '" + rowKey
                + "'").getFirst();
    }

    private Path memA() {
        TestMemory.importMemoryFixture("mem-a", workspace());
        TestMemory.build("mem-a", workspace());
        return workspace();
    }

    @Test
    void rejectThenClearIsRecordedInOrder() throws SQLException {
        memA();
        String id = evidenceOf("snr");

        DecisionResult rejected = TestMemory.decide(DecisionKind.REJECT, id, REASON, false, workspace());
        DecisionResult cleared = TestMemory.decide(DecisionKind.CLEAR, id, "reviewed again", false, workspace());

        assertThat(rejected.after()).isEqualTo(EvidenceStatus.REJECTED);
        assertThat(rejected.revision()).isEqualTo(2);
        assertThat(cleared.after()).isEqualTo(EvidenceStatus.ACTIVE);
        assertThat(TestImports.rows(workspace(), "SELECT seq || '|' || kind || '|' || reason || '|' || revision_id"
                + " || '|' || source || '|' || decided_at FROM memory_evidence_decision ORDER BY seq"))
                .containsExactly("1|REJECT|wrong polarity|2|LOCAL|2026-12-12T10:00:00Z",
                        "2|CLEAR|reviewed again|3|LOCAL|2026-12-12T10:00:00Z");
        assertThat(TestImports.rows(workspace(), "SELECT kind FROM memory_revision ORDER BY revision_id"))
                .containsExactly("BUILD", "DECISION", "DECISION");
    }

    @Test
    void flagNeverDowngradesARejection() throws SQLException {
        memA();
        String id = evidenceOf("snr");
        TestMemory.decide(DecisionKind.REJECT, id, REASON, false, workspace());
        assertThat(TestMemory.decide(DecisionKind.FLAG, id, "check", false, workspace()).after())
                .isEqualTo(EvidenceStatus.REJECTED);
    }

    @Test
    void clearingKeepsAutomaticFlags() throws SQLException {
        memA();
        String id = evidenceOf("sw");
        assertThat(TestMemory.decide(DecisionKind.REJECT, id, REASON, false, workspace()).after())
                .isEqualTo(EvidenceStatus.REJECTED);
        assertThat(TestMemory.decide(DecisionKind.CLEAR, id, "undo", false, workspace()).after())
                .isEqualTo(EvidenceStatus.FLAGGED);
    }

    @Test
    void unknownEvidenceIsRejected() {
        memA();
        assertThatThrownBy(() -> TestMemory.decide(DecisionKind.REJECT, "0".repeat(64), REASON, false, workspace()))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("unknown evidence");
        assertThatThrownBy(() -> TestMemory.decide(DecisionKind.REJECT, "x", " ", false, workspace()))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("--reason");
    }

    @Test
    void previewListsAffectedRowsAndWritesNothing() throws IOException, SQLException {
        Path input = Files.writeString(Files.createDirectories(directory.resolve("data")).resolve("d.jsonl"),
                row("a", "1", "\"textRu\": \"Сон\", \"textRuSource\": \"7.0 path\"") + row("b", "2", null)
                        + row("c", "3", null) + row("d", "4", null).replace("Sleep", "Waking"));
        TestImports.importFile("jsonl", "demo", input, workspace());
        TestMemory.build("demo", workspace());
        byte[] before = Files.readAllBytes(workspace().resolve("workspace.sqlite"));

        DecisionResult preview = TestMemory.decide(DecisionKind.REJECT, evidenceOf("a"), "test", true, workspace());

        assertThat(preview.preview()).isTrue();
        assertThat(preview.after()).isEqualTo(EvidenceStatus.REJECTED);
        assertThat(preview.affected()).extracting(DecisionResult.AffectedRow::rowKey).containsExactly("b", "c");
        assertThat(preview.affected()).allSatisfy(r -> {
            assertThat(r.before().decision()).isEqualTo(ReuseDecision.REUSABLE);
            assertThat(r.after().decision()).isEqualTo(ReuseDecision.NO_MATCH);
        });
        assertThat(Files.readAllBytes(workspace().resolve("workspace.sqlite"))).isEqualTo(before);

        DecisionResult recorded = TestMemory.decide(DecisionKind.REJECT, evidenceOf("a"), "test", false, workspace());
        assertThat(recorded.affected()).isEqualTo(preview.affected());
    }

    @Test
    void revisionAdvancesOnChangeOnly() throws SQLException {
        memA();
        assertThat(TestMemory.build("mem-a", workspace()).revision()).isEqualTo(1);
        assertThat(TestMemory.decide(DecisionKind.REJECT, evidenceOf("snr"), REASON, false, workspace()).revision())
                .isEqualTo(2);
    }

    private static String row(String key, String id, String label) {
        return "{\"datasetId\": \"demo\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\", \"structure\":"
                + " \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\", \"sourceText\": \"Sleep\""
                + (label == null ? "" : ", " + label) + "}\n";
    }
}
