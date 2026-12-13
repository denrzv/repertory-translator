package com.github.denrzv.repertorytranslator.application.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.KeyKind;
import com.github.denrzv.repertorytranslator.domain.memory.MatchForm;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LookupServiceTest {

    private static final String MEM_A = "mem-a";
    private static final String MEM_B = "mem-b";
    private static final String PERMITTED = "cross-dataset-reuse=permitted";

    @TempDir
    Path directory;

    private Path workspace() {
        return directory.resolve("ws");
    }

    private Path memA(String... rights) {
        TestMemory.importMemoryFixture(MEM_A, workspace(), rights);
        TestMemory.build(MEM_A, workspace());
        return workspace();
    }

    @Test
    void decisionsForTheMemAFixture() {
        TestMemory.Lookup lookup = TestMemory.lookup(MEM_A, memA());

        assertResult(lookup.row("smr").result(), ReuseDecision.HINT, KeyKind.TEXT);
        assertResult(lookup.row("s3wd").result(), ReuseDecision.REUSABLE, KeyKind.CHAPTER_PARENT);
        assertResult(lookup.row("sdv3").result(), ReuseDecision.CONFLICT, KeyKind.EXACT_PATH);
        assertThat(lookup.row("sdv3").result().forms()).extracting(MatchForm::text)
                .containsExactlyInAnyOrder("яркие", "живые");
        assertResult(lookup.row("spb2").result(), ReuseDecision.SUGGESTION, KeyKind.EXACT_PATH);
        assertResult(lookup.row("sps2").result(), ReuseDecision.HINT, KeyKind.EXACT_PATH);
        assertResult(lookup.row("spa2").result(), ReuseDecision.HINT, KeyKind.EXACT_PATH);
        assertThat(lookup.row("sps2").result().cappedByPolicy()).isTrue();
        assertThat(lookup.row("sps2").cappingPolicies()).containsEntry(MEM_A, 0);
        assertThat(lookup.row("spb2").result().forms().getFirst().supportByClass())
                .containsEntry(UpstreamClass.PARENT_TEXT, 1);
        assertResult(lookup.row("s3w").result(), ReuseDecision.NO_MATCH, null);
        assertThat(lookup.rows()).extracting(LookupRow::rowKey).doesNotContain("snr", "sw")
                .as("source order").startsWith("smr", "s1", "s1w");
        assertThat(lookup.report().selected()).isEqualTo(lookup.rows().size());
        assertThat(lookup.report().byDecision().values().stream().mapToLong(Long::longValue).sum())
                .isEqualTo(lookup.rows().size());
        assertThat(lookup.report().policies()).containsEntry(MEM_A, 0);
    }

    @Test
    void aRowDoesNotMatchItself() {
        TestMemory.Lookup lookup = TestMemory.lookupAll(MEM_A, memA());
        assertResult(lookup.row("snr").result(), ReuseDecision.NO_MATCH, null);
        assertResult(lookup.row("sm").result(), ReuseDecision.NO_MATCH, null);
    }

    @Test
    void crossDatasetReuseNeedsPermission() {
        memA();
        TestMemory.importMemoryFixture(MEM_B, workspace());
        assertThat(TestMemory.lookup(MEM_B, workspace()).rows()).extracting(r -> r.result().decision())
                .containsOnly(ReuseDecision.NO_MATCH);

        Path permitted = directory.resolve("permitted");
        TestMemory.importMemoryFixture(MEM_A, permitted, PERMITTED);
        TestMemory.build(MEM_A, permitted);
        TestMemory.importMemoryFixture(MEM_B, permitted);
        TestMemory.Lookup lookup = TestMemory.lookup(MEM_B, permitted);
        assertResult(lookup.row("snr").result(), ReuseDecision.REUSABLE, KeyKind.EXACT_PATH);
        assertThat(lookup.row("snr").result().forms().getFirst().sourceDatasets()).containsExactly(MEM_A);
        assertResult(lookup.row("hnr").result(), ReuseDecision.SUGGESTION, KeyKind.PARENT);
        assertResult(lookup.row("hn").result(), ReuseDecision.HINT, KeyKind.TEXT);
        assertResult(lookup.row("h").result(), ReuseDecision.NO_MATCH, null);
    }

    @Test
    void anotherSourceLanguageNeverMatches() {
        TestMemory.importMemoryFixture(MEM_A, workspace(), PERMITTED);
        TestMemory.build(MEM_A, workspace());
        TestMemory.importMemoryFixture("mem-de", workspace());
        assertThat(TestMemory.lookup("mem-de", workspace()).rows()).extracting(r -> r.result().decision())
                .containsOnly(ReuseDecision.NO_MATCH);
    }

    @Test
    void flatRowsMatchAtTheFlatExactPath() {
        TestMemory.importMemoryFixture("mem-flat", workspace());
        TestMemory.build("mem-flat", workspace());
        TestMemory.Lookup lookup = TestMemory.lookup("mem-flat", workspace());
        assertResult(lookup.row("f2").result(), ReuseDecision.REUSABLE, KeyKind.EXACT_PATH);
        assertResult(lookup.row("f4").result(), ReuseDecision.REUSABLE, KeyKind.EXACT_PATH);
    }

    @Test
    void identicalPathInAnotherSnapshotMatchesExactly() throws IOException {
        Path a = write("a.jsonl", "{\"datasetId\": \"demo\", \"rowKey\": \"x1\", \"rubricId\": \"1\", \"structure\":"
                + " \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\", \"sourceText\": \"Sleep\", \"textRu\": \"Сон\","
                + " \"textRuSource\": \"7.0 path\"}\n");
        Path b = write("b.jsonl", "{\"datasetId\": \"demo\", \"rowKey\": \"y9\", \"rubricId\": \"9\", \"structure\":"
                + " \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\", \"sourceText\": \"Sleep\"}\n");
        TestImports.importFile("jsonl", "demo", a, workspace());
        TestMemory.build("demo", workspace());
        String refB = TestImports.importFile("jsonl", "demo", b, workspace()).snapshot().ref().toString();
        TestMemory.Lookup lookup = TestMemory.lookup(new LookupRequest("demo", refB, null, false, false, List.of(),
                workspace()));
        assertResult(lookup.row("y9").result(), ReuseDecision.REUSABLE, KeyKind.EXACT_PATH);
    }

    @Test
    void quarantinedGapRowsAreNotMatched() throws IOException {
        Path ws = BuildMemoryServiceTest.synthesisWorkspace(directory);
        TestMemory.build(BuildMemoryServiceTest.SYNTHESIS, ws);
        TestMemory.Lookup lookup = TestMemory.lookup(BuildMemoryServiceTest.SYNTHESIS, ws);
        List<LookupRow> quarantined = lookup.rows().stream().filter(r -> !r.quarantineReasons().isEmpty()).toList();
        assertThat(quarantined).isNotEmpty().allSatisfy(r -> {
            assertThat(r.result().decision()).isEqualTo(ReuseDecision.QUARANTINED);
            assertThat(r.result().forms()).isEmpty();
        });
        assertThat(lookup.rows()).filteredOn(r -> r.result().decision() == ReuseDecision.QUARANTINED)
                .allSatisfy(r -> assertThat(r.quarantineReasons()).isNotEmpty());
        long gaps = TestImports.coverage(BuildMemoryServiceTest.SYNTHESIS, ws).scopes().stream()
                .filter(s -> s.scope().key().equals("MAIN")).findFirst().orElseThrow().labels().gaps();
        assertThat(lookup.report().selected()).as("every main-scope gap is looked up").isEqualTo(gaps);
    }

    @Test
    void rejectionChangesDependentsOnly() {
        TestMemory.Lookup before = TestMemory.lookup(MEM_A, memA());
        String restless = before.row("smr").result().dependencies().getFirst();

        TestMemory.decide(DecisionKind.REJECT, restless, "wrong polarity", false, workspace());

        TestMemory.Lookup after = TestMemory.lookup(MEM_A, workspace());
        assertResult(after.row("smr").result(), ReuseDecision.NO_MATCH, null);
        assertThat(after.row("smr").result().excluded()).isEqualTo(1);
        assertThat(after.row("s3wd").result()).isEqualTo(before.row("s3wd").result());
        assertThat(after.row("s3wd").revision()).isEqualTo(before.row("s3wd").revision() + 1);
    }

    @Test
    void untaggedEvidenceIsReusableOnlyUnderATrustedPolicy() {
        memA();
        TestMemory.setPolicy(MEM_A, "trusted synthetic fixture", workspace(), "missing=none");
        TestMemory.Lookup lookup = TestMemory.lookup(MEM_A, workspace());
        assertResult(lookup.row("sps2").result(), ReuseDecision.REUSABLE, KeyKind.EXACT_PATH);
        assertThat(lookup.report().policies()).containsEntry(MEM_A, 1);
    }

    @Test
    void thePolicyOfTheOwningDatasetApplies() {
        memA(PERMITTED);
        TestMemory.importMemoryFixture(MEM_B, workspace());
        TestMemory.setPolicy(MEM_B, "trust b", workspace(), "missing=none");
        assertResult(TestMemory.lookup(MEM_B, workspace()).row("sps").result(), ReuseDecision.HINT,
                KeyKind.EXACT_PATH);
        TestMemory.setPolicy(MEM_A, "trust a", workspace(), "missing=none");
        assertResult(TestMemory.lookup(MEM_B, workspace()).row("sps").result(), ReuseDecision.REUSABLE,
                KeyKind.EXACT_PATH);
    }

    @Test
    void historicalLookupsUseTheHistoricalPolicyAndDecisions() {
        TestMemory.Lookup atBuild = TestMemory.lookup(MEM_A, memA());
        long built = atBuild.report().revision();
        long relaxed = TestMemory.setPolicy(MEM_A, "relax", workspace(), "parent_text=none").revision();
        TestMemory.setPolicy(MEM_A, "tighten", workspace(), "parent_text=hint");
        String restless = atBuild.row("smr").result().dependencies().getFirst();
        TestMemory.decide(DecisionKind.REJECT, restless, "wrong", false, workspace());

        assertResult(at(relaxed).row("spb2").result(), ReuseDecision.REUSABLE, KeyKind.EXACT_PATH);
        assertResult(TestMemory.lookup(MEM_A, workspace()).row("spb2").result(), ReuseDecision.HINT,
                KeyKind.EXACT_PATH);
        TestMemory.Lookup again = at(built);
        assertThat(again.rows()).isEqualTo(atBuild.rows());
        assertThat(again.report()).isEqualTo(atBuild.report());
    }

    @Test
    void revisionSelection() throws SQLException {
        memA();
        assertThat(TestMemory.lookup(MEM_A, workspace()).report().revision()).isEqualTo(1);
        assertThatThrownBy(() -> at(999)).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("unknown memory revision 999");
        try (var store = TestMemory.STORAGE.openForWrite(workspace())) {
            store.createStagingRevision(RevisionKind.BUILD);
        }
        assertThatThrownBy(() -> at(2)).isInstanceOf(InvalidRequest.class).hasMessageContaining("not published");
        assertThat(TestMemory.lookup(MEM_A, workspace()).report().revision()).isEqualTo(1);
    }

    @Test
    void emptyMemoryIsRevisionZero() {
        TestMemory.importMemoryFixture(MEM_A, workspace());
        TestMemory.Lookup lookup = TestMemory.lookup(MEM_A, workspace());
        assertThat(lookup.report().revision()).isZero();
        assertThat(lookup.rows()).extracting(r -> r.result().decision()).containsOnly(ReuseDecision.NO_MATCH);
    }

    @Test
    void explicitRowKeys() {
        memA();
        TestMemory.Lookup lookup = TestMemory.lookup(new LookupRequest(MEM_A, null, null, false, false,
                List.of("snr", "smr"), workspace()));
        assertThat(lookup.rows()).extracting(LookupRow::rowKey).containsExactly("snr", "smr");
        assertThatThrownBy(() -> TestMemory.lookup(new LookupRequest(MEM_A, null, null, false, false,
                List.of("r999999"), workspace()))).isInstanceOf(InvalidRequest.class).hasMessageContaining("r999999");
    }

    @Test
    void lookupIsRepeatableAndReadOnly() throws IOException {
        memA();
        byte[] before = Files.readAllBytes(workspace().resolve("workspace.sqlite"));
        TestMemory.Lookup first = TestMemory.lookup(MEM_A, workspace());
        TestMemory.Lookup second = TestMemory.lookup(MEM_A, workspace());
        assertThat(second).isEqualTo(first);
        assertThat(Files.readAllBytes(workspace().resolve("workspace.sqlite"))).isEqualTo(before);
    }

    private TestMemory.Lookup at(long revision) {
        return TestMemory.lookup(new LookupRequest(MEM_A, null, revision, false, false, List.of(), workspace()));
    }

    private Path write(String name, String content) throws IOException {
        return Files.writeString(Files.createDirectories(directory.resolve("data")).resolve(name), content);
    }

    private static void assertResult(MatchResult result, ReuseDecision decision, KeyKind tier) {
        assertThat(result.decision()).as("decision").isEqualTo(decision);
        assertThat(result.tier()).as("tier").isEqualTo(tier);
    }
}
