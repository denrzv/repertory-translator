package com.github.denrzv.repertorytranslator.application.interchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.memory.LookupRow;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceId;
import com.github.denrzv.repertorytranslator.domain.memory.Origin;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.support.Bundles;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImportMemoryServiceTest {

    private static final String MEM_A = "mem-a";
    private static final String PERMITTED = "cross-dataset-reuse=permitted";
    private static final String EVIDENCE = "SELECT * FROM memory_evidence ORDER BY evidence_id";
    private static final String STATUS = "SELECT evidence_id FROM memory_evidence WHERE row_key = '";

    @TempDir
    Path directory;

    private Path ws(String name) {
        return directory.resolve(name);
    }

    /** W1: memory built from {@code mem-a} with a rejection of {@code snr}; returns its bundle. */
    private Path memABundle(String name, String... rights) throws SQLException {
        Path w1 = ws("w1-" + name);
        TestMemory.importMemoryFixture(MEM_A, w1, rights);
        TestMemory.build(MEM_A, w1);
        TestMemory.decide(DecisionKind.REJECT, id(w1, "snr"), "wrong polarity", false, w1);
        Path bundle = directory.resolve(name + ".jsonl");
        TestMemory.export(w1, bundle, null);
        return bundle;
    }

    private static String id(Path workspace, String rowKey) throws SQLException {
        return TestImports.rows(workspace, STATUS + rowKey + "'").getFirst();
    }

    @Test
    void importCreatesTheWorkspaceAndKeepsStatusesAndHistory() throws SQLException {
        Path bundle = memABundle("a");
        Path w2 = ws("new/w2");

        ImportMemoryResult result = TestMemory.importBundle(bundle, w2, null);

        assertThat(w2.resolve("workspace.sqlite")).exists();
        assertThat(result.published()).isTrue();
        assertThat(result.added()).isEqualTo(12);
        assertThat(result.unverifiedProvenance()).isEqualTo(12);
        assertThat(result.bundleSha256()).isEqualTo(TestImports.rows(w2,
                "SELECT DISTINCT bundle_sha256 FROM memory_evidence").getFirst());
        assertThat(TestMemory.status(w2).byStatus()).isEqualTo(TestMemory.status(ws("w1-a")).byStatus());
        assertThat(TestImports.rows(w2, "SELECT kind || '|' || reason || '|' || source FROM"
                + " memory_evidence_decision")).containsExactly("REJECT|wrong polarity|BUNDLE");
        assertThat(TestImports.rows(w2, "SELECT evidence_rule || '|' || auto_flags_json FROM memory_evidence_assessment"
                + " a JOIN memory_evidence e USING (evidence_id) WHERE e.row_key = 'sw'"))
                .containsExactly("tm-evidence-v1|[\"IDENTICAL_TO_SOURCE\",\"NO_CYRILLIC\"]");
    }

    @Test
    void repeatedImportAddsNothing() throws SQLException {
        Path bundle = memABundle("r");
        Path w2 = ws("w2");
        long first = TestMemory.importBundle(bundle, w2, null).revision();
        List<String> evidence = TestImports.rows(w2, EVIDENCE);

        ImportMemoryResult again = TestMemory.importBundle(bundle, w2, null);

        assertThat(again.published()).isFalse();
        assertThat(again.revision()).isEqualTo(first);
        assertThat(again.added()).isZero();
        assertThat(again.present()).isEqualTo(12);
        assertThat(again.differingHistory()).isZero();
        assertThat(TestImports.rows(w2, EVIDENCE)).isEqualTo(evidence);
        assertThat(TestImports.rows(w2, "SELECT revision_id FROM memory_revision")).containsExactly("1");
    }

    @Test
    void roundTripIsByteIdentical() throws IOException, SQLException {
        Path narrowed = directory.resolve("narrowed.jsonl");
        Path w0 = ws("w0");
        TestMemory.importMemoryFixture(MEM_A, w0, PERMITTED);
        TestMemory.build(MEM_A, w0);
        TestMemory.export(w0, narrowed, "dataset:mem-b");
        Path w1 = ws("w1");
        TestMemory.importBundle(narrowed, w1, null);
        TestMemory.importMemoryFixture("mem-flat", w1);
        TestMemory.build("mem-flat", w1);
        TestMemory.decide(DecisionKind.REJECT, id(w1, "snr"), "test", false, w1);
        TestMemory.decide(DecisionKind.CLEAR, id(w1, "snr"), "undo", false, w1);
        TestMemory.decide(DecisionKind.FLAG, id(w1, "sw"), "check", false, w1);
        Path b1 = directory.resolve("b1.jsonl");
        TestMemory.export(w1, b1, null);
        Path w2 = ws("w2");
        TestMemory.importBundle(b1, w2, null);
        Path b2 = directory.resolve("b2.jsonl");
        TestMemory.export(w2, b2, null);

        assertThat(Files.readAllBytes(b2)).isEqualTo(Files.readAllBytes(b1));
        assertThat(Files.readString(b1)).contains("\"reuseScope\":\"DATASET:mem-b\"", "\"kind\":\"CLEAR\"")
                .doesNotContain("policy", "bundle_sha256", "revision");
    }

    @Test
    void roundTripPreservesKeysAndLookupDecisions() throws IOException, SQLException {
        Path w1 = ws("w1");
        Path w2 = ws("w2");
        for (Path w : List.of(w1, w2)) {
            TestMemory.importMemoryFixture(MEM_A, w);
            TestMemory.importMemoryFixture("mem-flat", w);
            TestMemory.setPolicy(MEM_A, "same in both", w, "missing=suggestion");
        }
        TestMemory.build(MEM_A, w1);
        TestMemory.build("mem-flat", w1);
        Path bundle = directory.resolve("b.jsonl");
        TestMemory.export(w1, bundle, null);

        ImportMemoryResult result = TestMemory.importBundle(bundle, w2, null);

        assertThat(result.unverifiedProvenance()).isZero();
        String keys = "SELECT evidence_id || key_kind || key_hash FROM memory_evidence_key ORDER BY 1";
        assertThat(TestImports.rows(w2, keys)).isEqualTo(TestImports.rows(w1, keys));
        for (String dataset : List.of(MEM_A, "mem-flat")) {
            assertThat(apartFromRevision(TestMemory.lookupAll(dataset, w2).rows()))
                    .isEqualTo(apartFromRevision(TestMemory.lookupAll(dataset, w1).rows()));
        }
    }

    /** The rows with the revision read set to 0: two workspaces reach the same memory at different revisions. */
    private static List<LookupRow> apartFromRevision(List<LookupRow> rows) {
        return rows.stream().map(r -> new LookupRow(r.snapshotRef(), 0, r.rowKey(), r.nativeId(), r.sourceText(),
                r.quarantineReasons(), r.result(), r.policies(), r.cappingPolicies())).toList();
    }

    @Test
    void trustDoesNotTravel() throws IOException {
        Path w1 = ws("w1");
        TestMemory.importMemoryFixture(MEM_A, w1);
        TestMemory.build(MEM_A, w1);
        TestMemory.setPolicy(MEM_A, "trusted", w1, "missing=none");
        assertThat(TestMemory.lookup(MEM_A, w1).row("sps2").result().decision()).isEqualTo(ReuseDecision.REUSABLE);
        Path bundle = directory.resolve("b.jsonl");
        TestMemory.export(w1, bundle, null);
        Path w2 = ws("w2");
        TestMemory.importMemoryFixture(MEM_A, w2);

        TestMemory.importBundle(bundle, w2, null);

        assertThat(Files.readString(bundle)).doesNotContain("missing=none").doesNotContain("\"policy");
        LookupRow row = TestMemory.lookup(MEM_A, w2).row("sps2");
        assertThat(row.result().decision()).isEqualTo(ReuseDecision.HINT);
        assertThat(row.result().cappedByPolicy()).isTrue();
    }

    @Test
    void localDecisionsWinForExistingEvidence() throws SQLException {
        Path bundle = memABundle("l");
        Path w2 = ws("w2");
        TestMemory.importMemoryFixture(MEM_A, w2);
        TestMemory.build(MEM_A, w2);

        ImportMemoryResult result = TestMemory.importBundle(bundle, w2, null);

        assertThat(result.present()).isEqualTo(12);
        assertThat(result.differingHistory()).isEqualTo(1);
        assertThat(result.published()).isFalse();
        assertThat(TestMemory.status(w2).byStatus()).doesNotContainKey("REJECTED");
    }

    @Test
    void restrictedEntryStaysRestricted() throws SQLException {
        Path bundle = memABundle("s");
        Path w2 = ws("w2");
        TestMemory.importMemoryFixture("mem-b", w2);
        TestMemory.importBundle(bundle, w2, null);
        assertThat(TestImports.rows(w2, "SELECT DISTINCT reuse_scope FROM memory_evidence"))
                .containsExactly("DATASET:mem-a");
        assertThat(TestMemory.lookup("mem-b", w2).rows()).extracting(r -> r.result().decision())
                .containsOnly(ReuseDecision.NO_MATCH);
    }

    @Test
    void narrowScopeOnImport() throws SQLException {
        Path bundle = memABundle("n", PERMITTED);
        Path w2 = ws("w2");
        ImportMemoryResult narrowed = TestMemory.importBundle(bundle, w2, "dataset:mem-b");
        assertThat(narrowed.added()).isEqualTo(12);
        assertThat(TestImports.rows(w2, "SELECT DISTINCT reuse_scope FROM memory_evidence"))
                .containsExactly("DATASET:mem-b");
        Path w3 = ws("w3");
        Path restricted = memABundle("m");
        ImportMemoryResult excluded = TestMemory.importBundle(restricted, w3, "dataset:mem-b");
        assertThat(excluded.excludedByScope()).isEqualTo(12);
        assertThat(excluded.published()).isFalse();
    }

    @Test
    void tamperedBundleRejected() throws IOException, SQLException {
        Path bundle = memABundle("t");
        Path tampered = Files.writeString(directory.resolve("tampered.jsonl"),
                Files.readString(bundle).replaceFirst("\"targetText\":\"Сон\"", "\"targetText\":\"Сны\""));
        Path w2 = ws("w2");
        assertThatThrownBy(() -> TestMemory.importBundle(tampered, w2, null)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("the bundle digest does not match");
        assertThat(TestImports.rows(w2, EVIDENCE)).isEmpty();
        assertThat(w2.resolve("tmp").toFile().list()).isEmpty();
    }

    @Test
    void bundleInsideTheWorkspaceRejected() throws IOException, SQLException {
        Path bundle = memABundle("i");
        Path w2 = ws("w2");
        TestMemory.importBundle(bundle, w2, null);
        Path inside = Files.copy(bundle, w2.resolve("tmp/memory.jsonl"));
        assertThatThrownBy(() -> TestMemory.importBundle(inside, w2, null)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("inside the workspace");
    }

    @Test
    void futureFormatVersionRejected() throws IOException, SQLException {
        Path bundle = edited(memABundle("v"), 0, s -> s.replace("\"formatVersion\":1", "\"formatVersion\":2"));
        assertThatThrownBy(() -> TestMemory.importBundle(bundle, ws("w2"), null)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("unsupported bundle format version 2");
    }

    @Test
    void bundleModifiedDuringImport() throws SQLException {
        Path bundle = memABundle("c");
        Path w2 = ws("w2");
        ImportMemoryService service = new ImportMemoryService(TestMemory.mutation(), new LocalWorkspaceGuard(),
                TestMemory.STORAGE, TestMemory.BUNDLES, InputFingerprinter.standard(), () -> {
                    try {
                        Files.writeString(bundle, Files.readString(bundle) + "\n");
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
        assertThatThrownBy(() -> service.importBundle(new ImportMemoryRequest(bundle, null, w2)))
                .isInstanceOf(InputRejected.class).hasMessageContaining("the input changed during import");
        assertThat(TestImports.rows(w2, EVIDENCE)).isEmpty();
        assertThat(TestImports.rows(w2, "SELECT * FROM memory_revision")).isEmpty();
    }

    @Test
    void scopeInconsistentWithOwnRightsRejected() throws IOException, SQLException {
        Path bundle = memABundle("u");
        Path any = edited(bundle, 1, s -> s.replace("\"reuseScope\":\"DATASET:mem-a\"",
                "\"reuseScope\":\"ANY_DATASET\""));
        assertThatThrownBy(() -> TestMemory.importBundle(any, ws("w2"), null)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("ANY_DATASET");
        Path denied = edited(bundle, 1, s -> s.replace("\"reuseScope\":\"DATASET:mem-a\"",
                "\"reuseScope\":\"DATASET:b\"").replace("\"crossDatasetReuse\":\"UNKNOWN\"",
                "\"crossDatasetReuse\":\"DENIED\""));
        assertThatThrownBy(() -> TestMemory.importBundle(denied, ws("w3"), null))
                .isInstanceOf(InputRejected.class).hasMessageContaining("DATASET:b");
    }

    @Test
    void recordsMustAgreeWithTheLocalSnapshot() throws IOException, SQLException {
        Path bundle = memABundle("x");
        Path w2 = ws("w2");
        TestMemory.importMemoryFixture(MEM_A, w2);
        List<String> broader = List.of("\"reuseScope\":\"DATASET:mem-a\"", "\"reuseScope\":\"ANY_DATASET\"",
                "\"crossDatasetReuse\":\"UNKNOWN\"", "\"crossDatasetReuse\":\"PERMITTED\"");
        assertDisagrees(edited(bundle, 1, s -> replace(s, broader)), w2);
        assertDisagrees(edited(bundle, 1, s -> s.replace("\"pathKind\":\"RESOLVED\"", "\"pathKind\":\"FLAT\"")),
                w2);
        assertDisagrees(edited(bundle, lineOf(bundle, "\"rowKey\":\"snr\""), s -> s.replace(
                "\"context\":[\"Sleep\",\"night\"]", "\"context\":[\"Sleep\",\"day\"]")), w2);
        assertDisagrees(edited(bundle, lineOf(bundle, "\"rowKey\":\"snr\""), s -> s.replace(
                "\"flags\":[]", "\"flags\":[\"QUARANTINED_SOURCE\"]")), w2);
        assertDisagrees(relabelled(bundle, "snr", "неспокойный"), w2);
        assertThat(TestImports.rows(w2, EVIDENCE)).isEmpty();
    }

    @Test
    void quarantineMustMatchTheLocalRow() throws IOException, SQLException {
        Path synthesis = TestMemory.synthesisWorkspace(directory);
        TestMemory.build(TestMemory.SYNTHESIS, synthesis);
        Path bundle = directory.resolve("syn.jsonl");
        TestMemory.export(synthesis, bundle, null);
        int line = lineOf(bundle, "\"QUARANTINED_SOURCE\"");
        Path stripped = edited(bundle, line, s -> s.replaceFirst(",?\"QUARANTINED_SOURCE\",?", "")
                .replace("[,", "["));
        assertThat(Bundles.body(stripped).get(line)).doesNotContain("QUARANTINED_SOURCE");
        assertDisagrees(stripped, synthesis);
    }

    @Test
    void emptyAssessmentArrayIsRejectedForALocalQuarantinedRowAndForAnAbsentSnapshot()
            throws IOException, SQLException {
        Path synthesis = TestMemory.synthesisWorkspace(directory);
        TestMemory.build(TestMemory.SYNTHESIS, synthesis);
        Path bundle = directory.resolve("syn.jsonl");
        TestMemory.export(synthesis, bundle, null);
        int line = lineOf(bundle, "\"QUARANTINED_SOURCE\"");
        Path emptied = edited(bundle, line, s -> s.replaceFirst("\"assessments\":\\[[^\\]]*\\]}?\\]",
                "\"assessments\":[]"));
        assertThat(Bundles.body(emptied).get(line)).contains("\"assessments\":[]").doesNotContain("QUARANTINED");
        List<String> revisions = TestImports.rows(synthesis, "SELECT * FROM memory_revision");

        assertThatThrownBy(() -> TestMemory.importBundle(emptied, synthesis, null))
                .isInstanceOf(InputRejected.class).hasMessageContaining("has no tm-evidence-v1 assessment");
        assertThat(TestImports.rows(synthesis, "SELECT * FROM memory_revision")).isEqualTo(revisions);
        Path empty = ws("absent");
        assertThatThrownBy(() -> TestMemory.importBundle(emptied, empty, null))
                .isInstanceOf(InputRejected.class).hasMessageContaining("has no tm-evidence-v1 assessment");
        assertThat(TestImports.rows(empty, EVIDENCE)).isEmpty();
    }

    @Test
    void validationRequiresTheAssessmentEvenWhenTheReaderPassesARecordWithout() throws SQLException {
        Path bundle = memABundle("strip");
        MemoryBundles stripping = new MemoryBundles() {
            @Override
            public String write(Path output, long count, RecordSource records, Runnable beforePublish) {
                return TestMemory.BUNDLES.write(output, count, records, beforePublish);
            }

            @Override
            public long read(Path input, java.util.function.Consumer<BundleRecord> consumer) {
                return TestMemory.BUNDLES.read(input, rec -> consumer.accept(
                        new BundleRecord(rec.evidence(), List.of(), rec.decisions())));
            }
        };
        Path w2 = ws("w2");
        ImportMemoryService service = new ImportMemoryService(TestMemory.mutation(), new LocalWorkspaceGuard(),
                TestMemory.STORAGE, stripping, InputFingerprinter.standard());

        assertThatThrownBy(() -> service.importBundle(new ImportMemoryRequest(bundle, null, w2)))
                .isInstanceOf(InputRejected.class).hasMessageContaining("has no tm-evidence-v1 assessment");
        assertThat(TestImports.rows(w2, EVIDENCE)).isEmpty();
    }

    @Test
    void removedDeterministicFlagIsRejected() throws IOException, SQLException {
        Path synthesis = TestMemory.synthesisWorkspace(directory);
        TestMemory.build(TestMemory.SYNTHESIS, synthesis);
        Path bundle = directory.resolve("syn.jsonl");
        TestMemory.export(synthesis, bundle, null);
        int line = lineOf(bundle, "\"NO_CYRILLIC\"");
        Path removed = edited(bundle, line, s -> s.replaceFirst(",?\"NO_CYRILLIC\",?", "").replace("[,", "["));
        assertThat(Bundles.body(removed).get(line)).doesNotContain("NO_CYRILLIC");

        assertThatThrownBy(() -> TestMemory.importBundle(removed, ws("w2"), null))
                .isInstanceOf(InputRejected.class).hasMessageContaining("flags that do not match its texts");
    }

    @Test
    void storedEvidenceWithoutAssessmentFailsClosed() throws SQLException {
        Path w = ws("w");
        TestMemory.importMemoryFixture(MEM_A, w);
        TestMemory.build(MEM_A, w);
        String snr = id(w, "snr");
        // A workspace written by the earlier import that accepted "assessments": [].
        TestImports.execute(w, "DELETE FROM memory_evidence_assessment WHERE evidence_id = '" + snr + "'");

        assertThat(TestMemory.status(w).byStatus()).containsEntry("INVALIDATED", 1L);
        assertThat(TestMemory.lookup(MEM_A, w).rows()).allSatisfy(r -> assertThat(r.result().forms())
                .flatExtracting(f -> f.evidenceIds()).doesNotContain(snr));
        var cleared = TestMemory.decide(DecisionKind.CLEAR, snr, "try to lift", false, w);
        assertThat(cleared.after()).as("no decision lifts it").hasToString("INVALIDATED");
    }

    private void assertDisagrees(Path bundle, Path workspace) {
        assertThatThrownBy(() -> TestMemory.importBundle(bundle, workspace, null)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("disagrees with the local snapshot");
    }

    /** A one-record bundle whose label of {@code rowKey} is changed, with a recomputed evidence ID. */
    private Path relabelled(Path bundle, String rowKey, String label) throws IOException {
        List<String> body = Bundles.body(bundle);
        String rec = body.get(lineOf(bundle, "\"rowKey\":\"" + rowKey + "\""));
        String ref = field(rec, "snapshotRef");
        String newId = EvidenceId.of(Origin.SUPPLIED_LABEL, ref, rowKey, label);
        rec = rec.replace(field(rec, "evidenceId"), newId).replace("\"targetText\":\"" + field(rec, "targetText")
                + "\"", "\"targetText\":\"" + label + "\"");
        String header = body.getFirst().replaceFirst("\"records\":\\d+", "\"records\":1");
        return Bundles.reseal(directory.resolve("relabelled.jsonl"), List.of(header, rec));
    }

    private static String field(String line, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":\"([^\"]*)\"").matcher(line);
        if (!m.find()) {
            throw new AssertionError("no field " + name);
        }
        return m.group(1);
    }

    private static String replace(String s, List<String> pairs) {
        String result = s;
        for (int i = 0; i < pairs.size(); i += 2) {
            result = result.replace(pairs.get(i), pairs.get(i + 1));
        }
        return result;
    }

    private static int lineOf(Path bundle, String text) throws IOException {
        List<String> body = Bundles.body(bundle);
        for (int i = 1; i < body.size(); i++) {
            if (body.get(i).contains(text)) {
                return i;
            }
        }
        throw new AssertionError("no record contains " + text);
    }

    private Path edited(Path bundle, int line, UnaryOperator<String> edit) throws IOException {
        return Bundles.edited(bundle, directory.resolve("edited-" + System.nanoTime() + ".jsonl"), line, edit);
    }

}
