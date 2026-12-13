package com.github.denrzv.repertorytranslator.bootstrap;

import static com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.support.InterruptedPlan;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Separate-process lifecycle of {@code plan create} (design D8, D11): a creation killed after its first committed
 * item batch is invisible to readers, blocks writers while alive, and is recovered by the next mutating command.
 */
class PlanLifecycleIT {

    private static final String JAVA = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    private static final String WORKSPACE = "--workspace";
    private static final String DATASET = "plan";
    private static final String STAGING = "SELECT count(*) FROM translation_plan WHERE status = 'STAGING'";
    private static final String STAGED_ITEMS = "SELECT count(*) FROM plan_item";
    private static final String UNITS = "SELECT * FROM translation_unit ORDER BY unit_id";

    @TempDir
    Path dir;

    @Test
    void killedCreationIsInvisibleAndRecoveredByTheNextMutatingCommand() throws Exception {
        Path ws = dir.resolve("ws");
        TestImports.importFile("jsonl", DATASET, Path.of("src/test/resources/planning/plan-tree.jsonl"), ws);
        Process create = start(ws);
        List<String> units;
        try {
            assertThat(TestImports.rows(ws, STAGING)).as("the real creation staged its plan").containsExactly("1");
            assertThat(TestImports.rows(ws, STAGED_ITEMS)).isNotEqualTo(List.of("0"));
            units = TestImports.rows(ws, UNITS);
            CliCommandsTest.Run list = run(DATASET, "list", WORKSPACE, ws, "--json");
            assertThat(list.exit()).isZero();
            assertThat(list.json().get("plans")).as("readers ignore staging plans").isEmpty();
            CliCommandsTest.Run refused = run(DATASET, "create", "--dataset", DATASET, WORKSPACE, ws);
            assertThat(refused.exit()).as("a writer fails while the lock is held").isEqualTo(3);
        } finally {
            create.destroyForcibly();
            assertThat(create.waitFor(30, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(TestImports.rows(ws, STAGING)).as("still staged until a mutating command runs")
                .containsExactly("1");

        CliCommandsTest.Run build = run("memory", "build", "--dataset", DATASET, WORKSPACE, ws);
        assertThat(build.exit()).as(build.err()).isZero();

        assertThat(TestImports.rows(ws, STAGING)).containsExactly("0");
        assertThat(TestImports.rows(ws, STAGED_ITEMS)).containsExactly("0");
        assertThat(TestImports.rows(ws, UNITS)).as("units are never deleted").isEqualTo(units);
        CliCommandsTest.Run created = run(DATASET, "create", "--dataset", DATASET, WORKSPACE, ws, "--json");
        assertThat(created.exit()).as(created.err()).isZero();
        assertThat(created.json().get("status").stringValue()).isEqualTo("CREATED");
    }

    private static Process start(Path workspace) throws Exception {
        String nativeAccess = System.getProperty("test.classpath.native.arg", "--enable-native-access=ALL-UNNAMED");
        List<String> command = new ArrayList<>(List.of(JAVA, nativeAccess, "-cp",
                System.getProperty("java.class.path"), InterruptedPlan.class.getName(), workspace.toString(),
                DATASET));
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(),
                StandardCharsets.UTF_8));
        String line = CompletableFuture.supplyAsync(() -> {
            try {
                return reader.readLine();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).get(60, TimeUnit.SECONDS);
        assertThat(line).as("process signalled readiness").startsWith("READY");
        return process;
    }
}
