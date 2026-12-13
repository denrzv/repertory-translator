package com.github.denrzv.repertorytranslator.application.interchange;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.application.coverage.CoverageReport;
import com.github.denrzv.repertorytranslator.application.memory.LookupRequest;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code Source data untouched} and {@code Lookup at a memory revision} across every memory mutation. */
class SourceDataUntouchedTest {

    private static final String DIGESTS = "SELECT * FROM dataset_snapshot ORDER BY snapshot_id";
    private static final String MEM_A = "mem-a";

    @TempDir
    Path directory;

    @Test
    void memoryCommandsLeaveSnapshotsAndCoverageUnchangedAndOldRevisionsStable() throws SQLException {
        Path other = directory.resolve("other");
        TestMemory.importMemoryFixture("mem-flat", other);
        TestMemory.build("mem-flat", other);
        Path bundle = directory.resolve("flat.jsonl");
        TestMemory.export(other, bundle, null);

        Path ws = directory.resolve("ws");
        TestMemory.importMemoryFixture(MEM_A, ws);
        TestMemory.importMemoryFixture("mem-b", ws);
        List<String> digests = TestImports.rows(ws, DIGESTS);
        CoverageReport coverageA = TestImports.coverage(MEM_A, ws);
        CoverageReport coverageB = TestImports.coverage("mem-b", ws);

        TestMemory.build(MEM_A, ws);
        String id = TestImports.rows(ws, "SELECT evidence_id FROM memory_evidence WHERE row_key = 'snr'").getFirst();
        TestMemory.decide(DecisionKind.REJECT, id, "wrong", false, ws);
        TestMemory.Lookup atTwo = at(ws, 2);
        TestMemory.setPolicy(MEM_A, "relax", ws, "parent_text=none");
        TestMemory.importBundle(bundle, ws, null);

        assertThat(TestImports.rows(ws, DIGESTS)).isEqualTo(digests);
        assertThat(TestImports.coverage(MEM_A, ws)).isEqualTo(coverageA);
        assertThat(TestImports.coverage("mem-b", ws)).isEqualTo(coverageB);
        assertThat(TestImports.rows(ws, "SELECT kind FROM memory_revision ORDER BY revision_id"))
                .containsExactly("BUILD", "DECISION", "POLICY", "IMPORT");
        TestMemory.Lookup again = at(ws, 2);
        assertThat(again.rows()).isEqualTo(atTwo.rows());
        assertThat(again.report()).isEqualTo(atTwo.report());
    }

    private static TestMemory.Lookup at(Path ws, long revision) {
        return TestMemory.lookup(new LookupRequest(MEM_A, null, revision, false, false, List.of(), ws));
    }
}
