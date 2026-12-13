package com.github.denrzv.repertorytranslator.application.interchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.in.source.jsonl.JsonlSourceReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.application.importing.Fingerprint;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.ImportSnapshotService;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.SourceReaders;
import com.github.denrzv.repertorytranslator.application.memory.BuildResult;
import com.github.denrzv.repertorytranslator.application.memory.LookupRequest;
import com.github.denrzv.repertorytranslator.application.memory.LookupRow;
import com.github.denrzv.repertorytranslator.domain.memory.MatchForm;
import com.github.denrzv.repertorytranslator.support.Bundles;
import com.github.denrzv.repertorytranslator.support.SynthesisFixture;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Review MAJOR-02 (design D12): whichever order a bundle and its source snapshot arrive in, no evidence keeps
 * permissions broader than the authoritative local snapshot allows, history stays append-only and reproducible.
 */
class SnapshotRegistrationOrderTest {

    private static final String MEM_A = "mem-a";
    private static final String MEM_B = "mem-b";
    private static final String PERMITTED = "cross-dataset-reuse=permitted";
    private static final String MEMORY = "SELECT * FROM memory_evidence ORDER BY evidence_id";
    private static final String ASSESSMENTS = "SELECT * FROM memory_evidence_assessment ORDER BY rowid";
    private static final String DECISIONS = "SELECT * FROM memory_evidence_decision ORDER BY rowid";
    private static final String INVALIDATIONS = "SELECT reason, count(*) FROM memory_evidence_invalidation"
            + " GROUP BY reason ORDER BY reason";
    private static final String REVISIONS = "SELECT revision_id || ':' || kind || ':' || status || ':'"
            + " || COALESCE(summary_json, '') FROM memory_revision ORDER BY revision_id";

    @TempDir
    Path directory;

    /** A bundle of {@code mem-a} memory built where the snapshot was registered with {@code rights}. */
    private Path memABundle(String name, String... rights) {
        Path source = directory.resolve("source-" + name);
        TestMemory.importMemoryFixture(MEM_A, source, rights);
        TestMemory.build(MEM_A, source);
        Path bundle = directory.resolve(name + ".jsonl");
        TestMemory.export(source, bundle, null);
        return bundle;
    }

    private static List<LookupRow> lookupMemB(Path workspace, Long revision) {
        return TestMemory.lookup(new LookupRequest(MEM_B, null, revision, false, false, List.of(), workspace))
                .rows();
    }

    private static boolean usesMemA(List<LookupRow> rows) {
        return rows.stream().flatMap(r -> r.result().forms().stream()).map(MatchForm::sourceDatasets)
                .anyMatch(d -> d.contains(MEM_A));
    }

    @Test
    void bundleFirstThenSnapshotWithNarrowerRightsInvalidatesTheBroaderEvidence() throws SQLException, IOException {
        Path bundle = memABundle("permitted", PERMITTED);
        Path ws = directory.resolve("ws");
        TestMemory.importMemoryFixture(MEM_B, ws);
        ImportMemoryResult imported = TestMemory.importBundle(bundle, ws, null);
        assertThat(imported.unverifiedProvenance()).isEqualTo(imported.added()).isPositive();
        long bundleRevision = imported.revision();
        List<LookupRow> beforeRegistration = lookupMemB(ws, null);
        assertThat(usesMemA(beforeRegistration)).as("ANY_DATASET evidence serves mem-b before registration")
                .isTrue();
        List<String> evidence = TestImports.rows(ws, MEMORY);
        List<String> assessments = TestImports.rows(ws, ASSESSMENTS);
        List<String> decisions = TestImports.rows(ws, DECISIONS);

        ImportResult registered = TestMemory.importMemoryFixture(MEM_A, ws);

        assertThat(registered.reconciliation()).isNotNull();
        assertThat(registered.reconciliation().invalidated()).isEqualTo(imported.added());
        assertThat(registered.reconciliation().revision()).isEqualTo(bundleRevision + 1);
        assertThat(TestImports.rows(ws, INVALIDATIONS)).containsExactly("RIGHTS_MISMATCH|" + imported.added());
        assertThat(TestImports.rows(ws, REVISIONS)).last().asString()
                .isEqualTo((bundleRevision + 1) + ":IMPORT:PUBLISHED:{\"invalidatedBySnapshotImport\":"
                        + imported.added() + "}");
        assertThat(TestMemory.status(ws).byStatus()).containsOnlyKeys("INVALIDATED");
        assertThat(usesMemA(lookupMemB(ws, null))).as("invalidated evidence never serves mem-b").isFalse();
        assertThat(TestMemory.lookupAll(MEM_A, ws).rows()).allSatisfy(r -> assertThat(r.result().forms())
                .as("nor its own dataset").isEmpty());
        assertThat(lookupMemB(ws, bundleRevision)).as("the earlier revision reproduces exactly")
                .isEqualTo(beforeRegistration);
        assertThat(TestImports.rows(ws, MEMORY)).as("append-only").isEqualTo(evidence);
        assertThat(TestImports.rows(ws, ASSESSMENTS)).isEqualTo(assessments);
        assertThat(TestImports.rows(ws, DECISIONS)).isEqualTo(decisions);

        Path exported = directory.resolve("again.jsonl");
        ExportResult export = TestMemory.export(ws, exported, null);
        assertThat(export.exported()).isZero();
        assertThat(export.invalidated()).isEqualTo(imported.added());
        assertThat(Bundles.body(exported)).hasSize(1);

        BuildResult build = TestMemory.build(MEM_A, ws);
        assertThat(build.counts().present()).as("build sees the entries").isEqualTo(imported.added());
        assertThat(build.counts().invalidated()).as("already invalidated, not again").isZero();
        assertThat(build.published()).isFalse();
    }

    @Test
    void snapshotFirstThenBundleWithBroaderRightsIsRejected() throws SQLException {
        Path bundle = memABundle("permitted", PERMITTED);
        Path ws = directory.resolve("ws");
        TestMemory.importMemoryFixture(MEM_A, ws);

        assertThatThrownBy(() -> TestMemory.importBundle(bundle, ws, null)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("disagrees with the local snapshot").hasMessageContaining("RIGHTS_MISMATCH");
        assertThat(TestImports.rows(ws, MEMORY)).isEmpty();
        assertThat(TestImports.rows(ws, REVISIONS)).isEmpty();
    }

    @Test
    void agreeingBundleEvidenceIsKeptWithoutANewRevision() throws SQLException {
        Path bundle = memABundle("unknown");
        Path ws = directory.resolve("ws");
        ImportMemoryResult imported = TestMemory.importBundle(bundle, ws, null);
        List<String> revisions = TestImports.rows(ws, REVISIONS);
        var statusBefore = TestMemory.status(ws).byStatus();

        ImportResult registered = TestMemory.importMemoryFixture(MEM_A, ws);

        assertThat(registered.reconciliation()).isNull();
        assertThat(TestImports.rows(ws, REVISIONS)).isEqualTo(revisions);
        assertThat(TestImports.rows(ws, INVALIDATIONS)).isEmpty();
        assertThat(TestMemory.status(ws).byStatus()).isEqualTo(statusBefore).doesNotContainKey("INVALIDATED");
        assertThat(imported.added()).isPositive();
    }

    @Test
    void bundleFirstThenSnapshotThatQuarantinesTheRowInvalidatesOnlyThatEntry() throws IOException, SQLException {
        Path source = TestMemory.synthesisWorkspace(directory.resolve("source"));
        TestMemory.build(TestMemory.SYNTHESIS, source);
        Path bundle = directory.resolve("syn.jsonl");
        TestMemory.export(source, bundle, null);
        List<String> body = Bundles.body(bundle);
        int line = indexOf(body, "\"QUARANTINED_SOURCE\"");
        body.set(line, body.get(line).replaceFirst(",?\"QUARANTINED_SOURCE\",?", "").replace("[,", "["));
        Path stripped = Bundles.reseal(directory.resolve("stripped.jsonl"), body);
        Path ws = directory.resolve("ws");
        ImportMemoryResult imported = TestMemory.importBundle(stripped, ws, null);
        assertThat(imported.unverifiedProvenance()).as("the missing flag is taken as supplied").isPositive();

        ImportResult registered = TestImports.importFile("synthesis", TestMemory.SYNTHESIS,
                directory.resolve("source/data").resolve(SynthesisFixture.FILE_NAME), ws);

        assertThat(registered.reconciliation()).isNotNull();
        assertThat(registered.reconciliation().invalidated()).isOne();
        assertThat(TestImports.rows(ws, INVALIDATIONS)).containsExactly("ASSESSMENT_MISMATCH|1");
        assertThat(TestMemory.status(ws).byStatus()).containsEntry("INVALIDATED", 1L);
    }

    @Test
    void failureAfterStagingTheReconciliationPublishesNeither() throws SQLException {
        Path bundle = memABundle("permitted", PERMITTED);
        Path ws = directory.resolve("ws");
        TestMemory.importBundle(bundle, ws, null);
        List<String> revisions = TestImports.rows(ws, REVISIONS);
        AtomicInteger calls = new AtomicInteger();
        InputFingerprinter changingOnRecheck = path -> {
            Fingerprint real = InputFingerprinter.standard().fingerprint(path);
            return calls.incrementAndGet() == 2
                    ? new Fingerprint("0".repeat(64), real.size(), real.fileKey(), real.lastModified()) : real;
        };
        ImportSnapshotService service = new ImportSnapshotService(new SourceReaders(List.of(new JsonlSourceReader())),
                new LocalWorkspaceGuard(), TestMemory.STORAGE, changingOnRecheck);

        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest("jsonl", MEM_A,
                TestMemory.MEMORY.resolve(MEM_A + ".jsonl"), ws, null, null, List.of())))
                .isInstanceOf(InputRejected.class).hasMessage("the source changed during import");

        assertThat(TestImports.rows(ws, "SELECT count(*) FROM dataset_snapshot")).containsExactly("0");
        assertThat(TestImports.rows(ws, REVISIONS)).as("the staged revision is discarded").isEqualTo(revisions);
        assertThat(TestImports.rows(ws, "SELECT count(*) FROM memory_evidence_invalidation")).containsExactly("0");
        TestMemory.importMemoryFixture(MEM_A, ws);
        assertThat(TestImports.rows(ws, INVALIDATIONS)).as("a later registration still reconciles")
                .containsExactly("RIGHTS_MISMATCH|" + TestImports.rows(ws, "SELECT count(*) FROM memory_evidence")
                        .getFirst());
    }

    @Test
    void buildInvalidatesAnExistingEntryWhoseRightsDisagree() throws SQLException {
        Path ws = directory.resolve("ws");
        TestMemory.importMemoryFixture(MEM_A, ws);
        TestMemory.build(MEM_A, ws);
        // A workspace written before reconciliation existed: stored rights broader than the snapshot's.
        TestImports.execute(ws, "UPDATE memory_evidence SET rights_cross_dataset_reuse = 'PERMITTED',"
                + " reuse_scope = 'ANY_DATASET' WHERE row_key = 'snr'");
        List<String> evidence = TestImports.rows(ws, MEMORY);

        BuildResult build = TestMemory.build(MEM_A, ws);

        assertThat(build.published()).isTrue();
        assertThat(build.counts().invalidated()).isOne();
        assertThat(build.counts().added()).isZero();
        assertThat(TestImports.rows(ws, INVALIDATIONS)).containsExactly("RIGHTS_MISMATCH|1");
        assertThat(TestMemory.status(ws).byStatus()).containsEntry("INVALIDATED", 1L);
        assertThat(TestImports.rows(ws, MEMORY)).isEqualTo(evidence);
        BuildResult again = TestMemory.build(MEM_A, ws);
        assertThat(again.published()).isFalse();
        assertThat(again.counts().invalidated()).isZero();
    }

    private static int indexOf(List<String> body, String text) {
        for (int i = 1; i < body.size(); i++) {
            if (body.get(i).contains(text)) {
                return i;
            }
        }
        throw new AssertionError("no record contains " + text);
    }
}
