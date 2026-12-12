package com.github.denrzv.repertorytranslator.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.in.cli.ExitCodes;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceLock;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import picocli.CommandLine.Command;

/**
 * In-process tests for the {@code cli-contract} spec and the credential-protection scenarios of
 * {@code diagnostic-logging}. The process's real stdout/stderr are captured too, so output that bypasses the
 * CLI writers (for example log events) is detected.
 */
class CliContractTest {

    private static final String PROJECT_VERSION = System.getProperty("project.version");

    private final ByteArrayOutputStream processOut = new ByteArrayOutputStream();
    private final ByteArrayOutputStream processErr = new ByteArrayOutputStream();
    private PrintStream originalOut;
    private PrintStream originalErr;

    @BeforeEach
    void captureProcessStreams() {
        originalOut = System.out;
        originalErr = System.err;
        System.setOut(new PrintStream(processOut, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(processErr, true, StandardCharsets.UTF_8));
    }

    @AfterEach
    void restoreProcessStreams() {
        System.setOut(originalOut);
        System.setErr(originalErr);
    }

    private record Result(int exitCode, String out, String err) {
    }

    private Result run(Object command, String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int exitCode = command == null
                ? Main.execute(args, new PrintWriter(out), new PrintWriter(err))
                : Main.execute(command, args, new PrintWriter(out), new PrintWriter(err));
        return new Result(exitCode, out.toString(), err.toString() + processErr.toString(StandardCharsets.UTF_8));
    }

    private Result run(String... args) {
        Result result = run(null, args);
        assertThat(processOut.toString(StandardCharsets.UTF_8)).as("nothing bypasses the stdout writer").isEmpty();
        return result;
    }

    @ParameterizedTest
    @ValueSource(strings = {"--help", "-h"})
    void helpPrintsUsageToStdoutWithEmptyStderr(String option) {
        Result result = run(option);

        assertThat(result.exitCode()).isEqualTo(ExitCodes.OK);
        assertThat(result.out()).startsWith("Usage: repertory").contains("--help").contains("--version");
        assertThat(result.err()).isEmpty();
    }

    @Test
    void shortAndLongHelpAreIdentical() {
        assertThat(run("-h").out()).isEqualTo(run("--help").out());
    }

    @ParameterizedTest
    @ValueSource(strings = {"--version", "-V"})
    void versionPrintsBuildVersionToStdoutWithEmptyStderr(String option) {
        Result result = run(option);

        assertThat(PROJECT_VERSION).as("project.version system property from Surefire").isNotBlank();
        assertThat(result.exitCode()).isEqualTo(ExitCodes.OK);
        assertThat(result.out().strip()).isEqualTo("repertory " + PROJECT_VERSION);
        assertThat(result.out().lines()).hasSize(1);
        assertThat(result.err()).isEmpty();
    }

    @Test
    void shortAndLongVersionAreIdentical() {
        assertThat(run("-V").out()).isEqualTo(run("--version").out());
    }

    @Test
    void unknownOptionIsUsageError() {
        Result result = run("--bogus");

        assertThat(result.exitCode()).isEqualTo(ExitCodes.USAGE);
        assertThat(result.err()).contains("Unknown option: '--bogus'").contains("Usage: repertory");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void unexpectedPositionalArgumentIsUsageError() {
        Result result = run("frobnicate");

        assertThat(result.exitCode()).isEqualTo(ExitCodes.USAGE);
        assertThat(result.err()).contains("Unmatched argument: 'frobnicate'").contains("Usage: repertory");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void noArgumentsIsUsageError() {
        Result result = run();

        assertThat(result.exitCode()).isEqualTo(ExitCodes.USAGE);
        assertThat(result.err()).contains("Missing command").contains("Usage: repertory");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void internalFailurePrintsOneGenericLine() {
        Result result = run(new FailingCommand("database file /tmp/x is corrupt"));

        assertThat(result.exitCode()).isEqualTo(ExitCodes.INTERNAL_ERROR);
        assertThat(result.err().lines()).containsExactly(
                "repertory: internal error (IllegalStateException); " + InternalErrorReporter.DEBUG_HINT);
        assertThat(result.err()).doesNotContain("corrupt").doesNotContain("\tat ");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void rejectedInputExitsThreeWithItsMessage() {
        Result result = run(new ThrowingCommand(() -> new InputRejected("line 2: missing required field rowKey")));

        assertThat(result.exitCode()).isEqualTo(ExitCodes.DATA_REJECTED);
        assertThat(result.err().lines()).containsExactly("repertory: line 2: missing required field rowKey");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void rejectedWorkspaceExitsThree() {
        Result result = run(new ThrowingCommand(() -> new WorkspaceRejected("the workspace layout is unsafe")));

        assertThat(result.exitCode()).isEqualTo(ExitCodes.DATA_REJECTED);
        assertThat(result.err().lines()).containsExactly("repertory: the workspace layout is unsafe");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void invalidRequestExitsTwo() {
        Result result = run(new ThrowingCommand(() -> new InvalidRequest("the input file does not exist")));

        assertThat(result.exitCode()).isEqualTo(ExitCodes.USAGE);
        assertThat(result.err().lines()).containsExactly("repertory: the input file does not exist");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void typedFailureMessageStillPassesRedaction() {
        Result result = run(new ThrowingCommand(() -> new InputRejected("rejected sk-proj-ABCDEFGHIJKLMNOPQRSTUV")));

        assertThat(result.exitCode()).isEqualTo(ExitCodes.DATA_REJECTED);
        assertThat(result.err()).doesNotContain("sk-proj-ABCDEFGHIJKLMNOPQRSTUV").contains("[REDACTED]");
    }

    @Test
    void heldWorkspaceLockExitsThree(@TempDir Path dir) {
        Path workspace = dir.resolve("ws");
        try (WorkspaceLock lock = new LocalWorkspaceGuard().lock(workspace)) {
            assertThat(lock).isNotNull();
            Result result = run("import", "--adapter", "jsonl", "--dataset", "synthetic-tree", "--input",
                    "examples/rubrics.jsonl", "--workspace", workspace.toString());

            assertThat(result.exitCode()).isEqualTo(ExitCodes.DATA_REJECTED);
            assertThat(result.err().lines()).singleElement().asString()
                    .startsWith("repertory: the workspace is in use by another process");
            assertThat(result.out()).isEmpty();
        }
    }

    // --- credential protection (diagnostic-logging) ---

    @Test
    void keyShapedPositionalArgumentIsMasked() {
        Result result = run("sk-proj-ABCDEFGHIJKLMNOPQRSTUV");

        assertThat(result.exitCode()).isEqualTo(ExitCodes.USAGE);
        assertThat(result.err()).contains("Unmatched argument")
                .doesNotContain("sk-proj-ABCDEFGHIJKLMNOPQRSTUV")
                .contains("[REDACTED]");
    }

    @Test
    void quotedCredentialInPositionalArgumentIsMasked() {
        // Regression for review finding MAJOR-01.
        Result result = run("Authorization: \"Basic dXNlcjpwYXNz\"", "password='hunter2'");

        assertThat(result.exitCode()).isEqualTo(ExitCodes.USAGE);
        assertThat(result.err()).contains("Unmatched argument")
                .doesNotContain("dXNlcjpwYXNz")
                .doesNotContain("hunter2")
                .contains("[REDACTED]");
    }

    @Test
    void optionValueIsNeverEchoed() {
        Result result = run("--api-key=hunter2-not-key-shaped");

        assertThat(result.exitCode()).isEqualTo(ExitCodes.USAGE);
        assertThat(result.err()).contains("Unknown option: '--api-key=[REDACTED]'")
                .doesNotContain("hunter2-not-key-shaped");
    }

    @Test
    void optionValueIsNeverEchoedEvenWhenNotSecretLooking() {
        // Neither the option name nor the value matches a redaction pattern, so only the parameter-error
        // handler's "never echo option values" rule can keep the value out of stderr.
        Result result = run("--colour=hunter2-not-key-shaped");

        assertThat(result.exitCode()).isEqualTo(ExitCodes.USAGE);
        assertThat(result.err()).contains("Unknown option: '--colour=[REDACTED]'")
                .doesNotContain("hunter2-not-key-shaped");
    }

    @Test
    void internalFailureDoesNotLeakCredentialFromExceptionMessage() {
        Result result = run(new FailingCommand("upstream rejected Bearer abc123SECRETxyz"));

        assertThat(result.exitCode()).isEqualTo(ExitCodes.INTERNAL_ERROR);
        assertThat(result.err()).doesNotContain("abc123SECRETxyz").doesNotContain("upstream rejected");
    }

    @Command(name = "repertory")
    static final class ThrowingCommand implements Callable<Integer> {
        private final Supplier<RuntimeException> failure;

        ThrowingCommand(Supplier<RuntimeException> failure) {
            this.failure = failure;
        }

        @Override
        public Integer call() {
            throw failure.get();
        }
    }

    @Command(name = "repertory")
    static final class FailingCommand implements Callable<Integer> {
        private final String message;

        FailingCommand(String message) {
            this.message = message;
        }

        @Override
        public Integer call() {
            throw new IllegalStateException(message);
        }
    }
}
