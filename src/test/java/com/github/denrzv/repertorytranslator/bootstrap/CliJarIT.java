package com.github.denrzv.repertorytranslator.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the packaged executable JAR as a separate process (spec {@code build-verification}: executable artifact).
 * Each run uses an empty working directory and an environment reduced to PATH, JAVA_HOME and HOME, so no
 * credential or JVM-option variables leak in.
 */
class CliJarIT {

    private static final Path JAR = Path.of(System.getProperty("cli.jar", "missing.jar"));
    private static final String JAVA = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    private static final String PROJECT_VERSION = System.getProperty("project.version");

    @TempDir
    Path workDir;

    private record Result(int exitCode, String out, String err) {
    }

    @BeforeEach
    void jarExists() {
        assertThat(JAR).as("packaged JAR (system property cli.jar)").isRegularFile();
    }

    private Result run(String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(JAVA, "-jar", JAR.toAbsolutePath().toString()));
        command.addAll(List.of(args));
        Path outFile = Files.createTempFile("cli-out", ".txt");
        Path errFile = Files.createTempFile("cli-err", ".txt");
        try {
            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(workDir.toFile())
                    .redirectOutput(outFile.toFile())
                    .redirectError(errFile.toFile());
            Map<String, String> env = builder.environment();
            Map<String, String> kept = new java.util.HashMap<>();
            for (String name : List.of("PATH", "JAVA_HOME", "HOME")) {
                String value = System.getenv(name);
                if (value != null) {
                    kept.put(name, value);
                }
            }
            env.clear();
            env.putAll(kept);
            Process process = builder.start();
            assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("CLI finished in time").isTrue();
            return new Result(process.exitValue(),
                    Files.readString(outFile, StandardCharsets.UTF_8),
                    Files.readString(errFile, StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(outFile);
            Files.deleteIfExists(errFile);
        }
    }

    private void assertWorkDirEmpty() throws IOException {
        try (Stream<Path> entries = Files.list(workDir)) {
            assertThat(entries).as("CLI must not create files in the working directory").isEmpty();
        }
    }

    @Test
    void helpExitsZeroWithEmptyStderr() throws Exception {
        Result result = run("--help");

        assertThat(result.exitCode()).isZero();
        assertThat(result.out()).startsWith("Usage: repertory");
        assertThat(result.err()).isEmpty();
        assertWorkDirEmpty();
    }

    @Test
    void shortAndLongVersionPrintBuildVersionWithEmptyStderr() throws Exception {
        for (String option : List.of("--version", "-V")) {
            Result result = run(option);

            assertThat(result.exitCode()).as(option).isZero();
            assertThat(result.out().strip()).as(option).isEqualTo("repertory " + PROJECT_VERSION);
            assertThat(result.err()).as(option).isEmpty();
        }
        assertWorkDirEmpty();
    }

    @Test
    void unknownOptionExitsTwoWithDiagnosticOnStderr() throws Exception {
        Result result = run("--bogus");

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("Unknown option: '--bogus'");
        assertThat(result.out()).isEmpty();
        assertWorkDirEmpty();
    }

    @Test
    void optionValueIsNotEchoed() throws Exception {
        Result result = run("--api-key=hunter2-not-key-shaped");

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("--api-key").doesNotContain("hunter2-not-key-shaped");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void noArgumentsExitsTwoWithUsageOnStderr() throws Exception {
        Result result = run();

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.err()).contains("Usage: repertory");
        assertThat(result.out()).isEmpty();
        assertWorkDirEmpty();
    }
}
