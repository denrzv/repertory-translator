package com.github.denrzv.repertorytranslator.bootstrap;

import static com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.WorkspaceLockHolder;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Multi-process lock and crash-recovery tests (spec {@code workspace-storage}). A separate JVM running
 * {@link WorkspaceLockHolder} holds the workspace lock with a staged snapshot and a managed temporary file.
 */
class WorkspaceConcurrencyIT {

    private static final String JAVA = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    private static final String TREE = "synthetic-tree";
    private static final String DEMO = "demo";
    private static final String WORKSPACE = "--workspace";
    private static final String STAGED = "SELECT count(*) FROM dataset_snapshot WHERE status = 'STAGING'";
    private static final String STAGED_ROWS = "SELECT count(*) FROM source_rubric WHERE row_key = 'h1'";

    @TempDir
    Path dir;

    private CliCommandsTest.Run importFile(String dataset, String input, Path workspace) {
        return run("import", "--adapter", "jsonl", "--dataset", dataset, "--input", input, WORKSPACE, workspace);
    }

    private static Process startHolder(Path workspace) throws Exception {
        String nativeAccess = System.getProperty("test.classpath.native.arg", "--enable-native-access=ALL-UNNAMED");
        return new ProcessBuilder(JAVA, nativeAccess, "-cp", System.getProperty("java.class.path"),
                WorkspaceLockHolder.class.getName(), workspace.toString())
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
    }

    private static String awaitReady(Process holder) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(holder.getInputStream(), StandardCharsets.UTF_8));
        String line = CompletableFuture.supplyAsync(() -> {
            try {
                return reader.readLine();
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).get(60, TimeUnit.SECONDS);
        assertThat(line).as("holder signalled readiness").startsWith("READY ");
        return line.substring("READY ".length());
    }

    @Test
    void concurrentImportIsRefusedAndAKilledHolderIsRecovered() throws Exception {
        Path workspace = dir.resolve("ws");
        assertThat(importFile(TREE, "examples/rubrics.jsonl", workspace).exit()).isZero();
        Process holder = startHolder(workspace);
        try {
            Path temporary = workspace.resolve("tmp").resolve(awaitReady(holder));

            CliCommandsTest.Run refused = importFile(DEMO, "src/test/resources/fixtures/jsonl/tree.jsonl", workspace);
            assertThat(refused.exit()).isEqualTo(3);
            assertThat(refused.out()).isEmpty();
            assertThat(refused.err()).startsWith("repertory: the workspace is in use by another process");
            assertThat(TestImports.rows(workspace, STAGED)).containsExactly("1");
            assertThat(TestImports.rows(workspace, STAGED_ROWS)).containsExactly("1");
            assertThat(temporary).hasContent("held");

            CliCommandsTest.Run coverage = run("coverage", "--dataset", TREE, WORKSPACE, workspace, "--json");
            assertThat(coverage.exit()).isZero();
            assertThat(coverage.json().get("snapshot").get("reference").stringValue()).startsWith(TREE + ":");
            CliCommandsTest.Run staged = run("coverage", "--dataset", WorkspaceLockHolder.DATASET, WORKSPACE,
                    workspace);
            assertThat(staged.exit()).as("a staged snapshot is never reported").isEqualTo(2);

            holder.destroyForcibly();
            assertThat(holder.waitFor(30, TimeUnit.SECONDS)).isTrue();

            CliCommandsTest.Run recovered = importFile(DEMO, "src/test/resources/fixtures/jsonl/tree.jsonl", workspace);
            assertThat(recovered.exit()).isZero();
            assertThat(TestImports.rows(workspace, STAGED)).containsExactly("0");
            assertThat(TestImports.rows(workspace, STAGED_ROWS)).containsExactly("0");
            assertThat(temporary).doesNotExist();
            assertThat(TestImports.rows(workspace, "SELECT dataset_id FROM dataset_snapshot ORDER BY dataset_id"))
                    .isEqualTo(List.of(DEMO, TREE));
        } finally {
            holder.destroyForcibly();
        }
    }
}
