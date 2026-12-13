package com.github.denrzv.repertorytranslator.bootstrap;

import static com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.support.InterruptedBuild;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import com.github.denrzv.repertorytranslator.support.WorkspaceLockHolder;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Multi-process lifecycle tests of the memory commands (spec {@code workspace-storage} delta, design D10): a held
 * lock refuses every mutating command, and abandoned snapshot staging, memory staging and staged reassessments
 * are recovered by the next mutating command of any kind.
 */
class MemoryLifecycleIT {

    private static final String JAVA = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    private static final String WORKSPACE = "--workspace";
    private static final String MEM_A = "mem-a";
    private static final String REASON = "--reason";
    private static final String STAGING = "SELECT count(*) FROM memory_revision WHERE status = 'STAGING'";
    private static final String PUBLISHED = "SELECT * FROM memory_revision WHERE status = 'PUBLISHED'"
            + " ORDER BY revision_id";
    private static final String EVIDENCE = "SELECT * FROM memory_evidence ORDER BY evidence_id";
    private static final String MEM_FLAT = "mem-flat";
    private static final String HELD_EVIDENCE = "SELECT count(*) FROM memory_evidence WHERE dataset_id = '"
            + MEM_FLAT + "'";
    private static final String STAGED_SNAPSHOTS = "SELECT count(*) FROM dataset_snapshot WHERE status = 'STAGING'";
    private static final String TREE_INPUT = "src/test/resources/fixtures/jsonl/tree.jsonl";

    @TempDir
    Path dir;

    private Path ws;

    @BeforeEach
    void memA() {
        ws = dir.resolve("ws");
        TestMemory.importMemoryFixture(MEM_A, ws);
        TestMemory.build(MEM_A, ws);
    }

    private static Process startHolder(String... args) throws Exception {
        return start(WorkspaceLockHolder.class, args);
    }

    /** Starts a real build that stops after its first committed batch, holding the lock, and waits for it. */
    private static Process startInterruptedBuild(Path workspace, String dataset, String rule) throws Exception {
        return start(InterruptedBuild.class, workspace.toString(), dataset, rule);
    }

    private static Process start(Class<?> main, String... args) throws Exception {
        String nativeAccess = System.getProperty("test.classpath.native.arg", "--enable-native-access=ALL-UNNAMED");
        List<String> command = new ArrayList<>(List.of(JAVA, nativeAccess, "-cp",
                System.getProperty("java.class.path"), main.getName()));
        command.addAll(List.of(args));
        Process holder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        BufferedReader reader = new BufferedReader(new InputStreamReader(holder.getInputStream(),
                StandardCharsets.UTF_8));
        String line = CompletableFuture.supplyAsync(() -> {
            try {
                return reader.readLine();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).get(60, TimeUnit.SECONDS);
        assertThat(line).as("process signalled readiness").startsWith("READY");
        return holder;
    }

    private static void kill(Process holder) throws InterruptedException {
        holder.destroyForcibly();
        assertThat(holder.waitFor(30, TimeUnit.SECONDS)).isTrue();
    }

    private String evidenceOf(String rowKey) throws SQLException {
        return TestImports.rows(ws, "SELECT evidence_id FROM memory_evidence WHERE row_key = '" + rowKey + "'")
                .getFirst();
    }

    private List<byte[]> databaseBytes() throws IOException {
        List<byte[]> bytes = new ArrayList<>();
        for (String name : List.of("workspace.sqlite", "workspace.sqlite-wal")) {
            Path file = ws.resolve(name);
            bytes.add(Files.exists(file) ? Files.readAllBytes(file) : new byte[0]);
        }
        return bytes;
    }

    @Test
    void everyMutatingCommandIsRefusedUnderAHeldLock() throws Exception {
        Path other = dir.resolve("other");
        TestMemory.importMemoryFixture("mem-flat", other);
        TestMemory.build("mem-flat", other);
        Path bundle = dir.resolve("flat.jsonl");
        TestMemory.export(other, bundle, null);
        String id = evidenceOf("snr");
        List<Object[]> commands = List.of(
                new Object[] {"import", "--adapter", "jsonl", "--dataset", "demo", "--input", TREE_INPUT},
                new Object[] {"memory", "build", "--dataset", MEM_A},
                new Object[] {"memory", "import", "--input", bundle},
                new Object[] {"memory", "evidence", "reject", "--evidence", id, REASON, "x"},
                new Object[] {"memory", "policy", "set", "--dataset", MEM_A, "--cap", "text=hint", REASON, "x"},
                new Object[] {"glossary", "approve", "--source-language", "en", "--target-language", "ru",
                    "--source-term", "restless", "--target-term", "беспокойный"},
                new Object[] {"glossary", "retire", "--entry", "g1", REASON, "x"});
        Process holder = startHolder(ws.toString());
        try {
            List<byte[]> before = databaseBytes();
            for (Object[] command : commands) {
                List<Object> args = new ArrayList<>(List.of(command));
                args.addAll(List.of(WORKSPACE, ws));
                CliCommandsTest.Run refused = run(args.toArray());
                assertThat(refused.exit()).as(String.join(" ", args.stream().map(String::valueOf).toList()))
                        .isEqualTo(3);
                assertThat(refused.out()).isEmpty();
                assertThat(refused.err()).contains("the workspace is in use by another process");
                assertThat(databaseBytes()).as("workspace database unchanged").containsExactlyElementsOf(before);
            }
        } finally {
            kill(holder);
        }
    }

    @Test
    void killedBuildIsIgnoredByReadsAndRecoveredByTheNextBuild() throws Exception {
        TestMemory.importMemoryFixture(MEM_FLAT, ws);
        String lookup = run("memory", "lookup", "--dataset", MEM_FLAT, WORKSPACE, ws, "--jsonl").out();
        List<String> published = TestImports.rows(ws, PUBLISHED);
        List<String> evidence = TestImports.rows(ws, EVIDENCE);
        Process build = startInterruptedBuild(ws, MEM_FLAT, "tm-evidence-v1");
        try {
            assertThat(TestImports.rows(ws, STAGING)).as("the real build committed a staged batch")
                    .containsExactly("1");
            assertThat(TestImports.rows(ws, HELD_EVIDENCE)).isNotEqualTo(List.of("0"));
            assertThat(run("memory", "lookup", "--dataset", MEM_FLAT, WORKSPACE, ws, "--jsonl").out())
                    .as("lookup ignores staged rows").isEqualTo(lookup);
            assertThat(run("memory", "status", WORKSPACE, ws, "--json").json().get("evidence").asLong())
                    .isEqualTo(evidence.size());
            CliCommandsTest.Run refused = run("memory", "build", "--dataset", MEM_FLAT, WORKSPACE, ws);
            assertThat(refused.exit()).as("a build fails while another process holds the lock").isEqualTo(3);
        } finally {
            kill(build);
        }
        assertThat(TestImports.rows(ws, PUBLISHED)).isEqualTo(published);

        CliCommandsTest.Run rebuilt = run("memory", "build", "--dataset", MEM_FLAT, WORKSPACE, ws, "--json");

        assertThat(rebuilt.exit()).as(rebuilt.err()).isZero();
        assertThat(rebuilt.json().get("revision").asLong()).as("the discarded revision ID is not reused")
                .isEqualTo(3);
        assertThat(TestImports.rows(ws, STAGING)).containsExactly("0");
        assertThat(TestImports.rows(ws, "SELECT count(DISTINCT revision_id) FROM memory_evidence WHERE dataset_id"
                + " = '" + MEM_FLAT + "'")).containsExactly("1");
        assertThat(TestImports.rows(ws, "SELECT * FROM memory_evidence WHERE dataset_id = 'mem-a'"
                + " ORDER BY evidence_id")).isEqualTo(evidence);
        String[] temporary = ws.resolve("tmp").toFile().list();
        assertThat(temporary == null ? new String[0] : temporary).isEmpty();
    }

    @Test
    void memoryStagingIsRecoveredByASnapshotImport() throws Exception {
        TestMemory.importMemoryFixture(MEM_FLAT, ws);
        List<String> published = TestImports.rows(ws, PUBLISHED);
        List<String> evidence = TestImports.rows(ws, EVIDENCE);
        kill(startInterruptedBuild(ws, MEM_FLAT, "tm-evidence-v1"));
        assertThat(TestImports.rows(ws, STAGING)).containsExactly("1");

        CliCommandsTest.Run imported = run("import", "--adapter", "jsonl", "--dataset", "demo", "--input",
                TREE_INPUT, WORKSPACE, ws);

        assertThat(imported.exit()).as(imported.err()).isZero();
        assertThat(TestImports.rows(ws, STAGING)).containsExactly("0");
        assertThat(TestImports.rows(ws, HELD_EVIDENCE)).containsExactly("0");
        assertThat(TestImports.rows(ws, PUBLISHED)).isEqualTo(published);
        assertThat(TestImports.rows(ws, EVIDENCE)).isEqualTo(evidence);
    }

    @Test
    void snapshotStagingIsRecoveredByAMemoryCommand() throws Exception {
        List<String> snapshots = TestImports.rows(ws, "SELECT * FROM dataset_snapshot WHERE status = 'PUBLISHED'");
        kill(startHolder(ws.toString()));
        assertThat(TestImports.rows(ws, STAGED_SNAPSHOTS)).containsExactly("1");

        CliCommandsTest.Run policy = run("memory", "policy", "set", "--dataset", MEM_A, "--cap", "text=hint",
                REASON, "recover", WORKSPACE, ws);

        assertThat(policy.exit()).as(policy.err()).isZero();
        assertThat(TestImports.rows(ws, STAGED_SNAPSHOTS)).containsExactly("0");
        assertThat(TestImports.rows(ws, "SELECT count(*) FROM source_rubric WHERE row_key = 'h1'"))
                .containsExactly("0");
        assertThat(TestImports.rows(ws, "SELECT * FROM dataset_snapshot WHERE status = 'PUBLISHED'"))
                .isEqualTo(snapshots);
        assertThat(ws.resolve("tmp").toFile().list()).isEmpty();
    }

    @Test
    void interruptedReassessmentLeavesARejectionIntact() throws Exception {
        String id = evidenceOf("snr");
        assertThat(run("memory", "evidence", "reject", "--evidence", id, REASON, "wrong", WORKSPACE, ws).exit())
                .isZero();
        JsonNodeCounts before = counts();
        String testRule = "SELECT count(*) FROM memory_evidence_assessment WHERE evidence_rule = '"
                + InterruptedBuild.TEST_RULE + "'";
        kill(startInterruptedBuild(ws, MEM_A, InterruptedBuild.TEST_RULE));
        assertThat(TestImports.rows(ws, testRule)).as("the real reassessment staged its assessments")
                .isNotEqualTo(List.of("0"));
        assertThat(TestImports.rows(ws, "SELECT count(*) FROM memory_evidence")).containsExactly("12");
        assertThat(counts()).as("staged assessments are invisible").isEqualTo(before);

        CliCommandsTest.Run policy = run("memory", "policy", "set", "--dataset", MEM_A, "--cap", "text=hint",
                REASON, "recover", WORKSPACE, ws, "--json");

        assertThat(policy.exit()).as(policy.err()).isZero();
        assertThat(policy.json().get("revision").asLong()).as("the discarded revision ID is not reused")
                .isEqualTo(4);
        assertThat(TestImports.rows(ws, testRule)).containsExactly("0");
        assertThat(TestImports.rows(ws, STAGING)).containsExactly("0");
        assertThat(counts()).isEqualTo(before);
    }

    /** Status counts as reported by {@code memory status}. */
    private record JsonNodeCounts(String byStatus, String byFlag) {
    }

    private JsonNodeCounts counts() {
        var json = run("memory", "status", WORKSPACE, ws, "--json").json();
        assertThat(json.get("byStatus").get("REJECTED").asLong()).isEqualTo(1);
        return new JsonNodeCounts(json.get("byStatus").toString(), json.get("byFlag").toString());
    }
}
