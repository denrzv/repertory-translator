package com.github.denrzv.repertorytranslator.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.support.SynthesisFixture;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs the packaged executable JAR as a separate process (spec {@code build-verification}: executable artifact).
 * Each run uses an empty working directory and an environment reduced to PATH, JAVA_HOME and HOME, so no
 * credential or JVM-option variables leak in.
 */
class CliJarIT {

    private static final Path JAR = Path.of(System.getProperty("cli.jar", "missing.jar"));
    private static final String JAVA = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    private static final String PROJECT_VERSION = System.getProperty("project.version");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String IMPORT = "import";
    private static final String COVERAGE = "coverage";
    private static final String DATASET = "--dataset";
    private static final String JSON = "--json";
    private static final String HELP = "--help";
    private static final String PROVIDER = "provider";
    private static final String CREDENTIAL_SENTINEL = "credential-sentinel-never-printed";
    /** Any socket the JVM opens through the default proxy selector fails: there is no proxy on that port. */
    private static final List<String> NO_NETWORK = List.of("-DsocksProxyHost=127.0.0.1", "-DsocksProxyPort=9",
            "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=9", "-Dhttps.proxyHost=127.0.0.1",
            "-Dhttps.proxyPort=9");

    @TempDir
    Path workDir;

    private record Result(int exitCode, String out, String err) {
    }

    @BeforeEach
    void jarExists() {
        assertThat(JAR).as("packaged JAR (system property cli.jar)").isRegularFile();
    }

    private Result run(String... args) throws IOException, InterruptedException {
        return run(Map.of(), List.of(), args);
    }

    /** Runs with extra environment variables and JVM options added to the reduced environment. */
    private Result run(Map<String, String> extraEnv, List<String> jvmOptions, String... args)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(JAVA));
        command.addAll(jvmOptions);
        command.addAll(List.of("-jar", JAR.toAbsolutePath().toString()));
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
            env.putAll(extraEnv);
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

    @Test
    void memoryAndGlossaryHelpCreateNothing() throws Exception {
        for (String[] args : List.of(new String[] {"memory", HELP}, new String[] {"memory", "evidence", "reject", HELP},
                new String[] {"glossary", "candidates", HELP})) {
            Result result = run(args);
            assertThat(result.exitCode()).isZero();
            assertThat(result.out()).startsWith("Usage:");
            assertThat(result.err()).isEmpty();
        }
        assertWorkDirEmpty();
    }

    @Test
    void subcommandHelpCreatesNothing() throws Exception {
        for (String subcommand : List.of(IMPORT, COVERAGE, PROVIDER)) {
            Result result = run(subcommand, HELP);

            assertThat(result.exitCode()).as(subcommand).isZero();
            assertThat(result.out()).as(subcommand).startsWith("Usage: repertory " + subcommand);
            assertThat(result.err()).as(subcommand).isEmpty();
        }
        assertWorkDirEmpty();
    }

    @Test
    void importsJsonlIntoTheDefaultWorkspaceAndReportsCoverage() throws Exception {
        String input = Path.of("examples/rubrics.jsonl").toAbsolutePath().toString();

        Result imported = run(IMPORT, "--adapter", "jsonl", DATASET, "synthetic-tree", "--input", input, JSON);
        Result coverage = run(COVERAGE, DATASET, "synthetic-tree", JSON);

        assertThat(imported.exitCode()).isZero();
        assertThat(imported.err()).as("no native-access warning or other diagnostics").isEmpty();
        JsonNode summary = MAPPER.readTree(imported.out());
        assertThat(summary.get("status").stringValue()).isEqualTo("IMPORTED");
        assertThat(summary.get("rows").longValue()).isEqualTo(3);
        assertThat(workDir.resolve("workspace/workspace.sqlite")).isRegularFile();
        assertThat(coverage.exitCode()).isZero();
        assertThat(coverage.err()).isEmpty();
        JsonNode report = MAPPER.readTree(coverage.out());
        assertThat(report.get("basis").stringValue()).isEqualTo("SUPPLIED");
        assertThat(report.get("snapshot").get("reference").stringValue())
                .isEqualTo(summary.get("reference").stringValue());
        JsonNode all = report.get("scopes").get(0);
        assertThat(all.get("scope").stringValue()).isEqualTo("ALL");
        assertThat(all.get("suppliedLabels").longValue()).isEqualTo(2);
        assertThat(all.get("completePaths").longValue()).isEqualTo(1);
    }

    @Test
    void importsTheSynthesisFixtureAndReportsScopes(@TempDir Path data) throws Exception {
        Path input = SynthesisFixture.base().buildIn(data);
        String workspace = workDir.resolve("ws").toString();

        Result imported = run(IMPORT, "--adapter", "synthesis", DATASET, "synthesis", "--input", input.toString(),
                "--workspace", workspace, JSON);
        Result coverage = run(COVERAGE, DATASET, "synthesis", "--workspace", workspace, JSON);

        assertThat(imported.exitCode()).isZero();
        assertThat(imported.err()).isEmpty();
        assertThat(MAPPER.readTree(imported.out()).get("rows").longValue()).isEqualTo(16);
        assertThat(coverage.exitCode()).isZero();
        assertThat(coverage.err()).isEmpty();
        assertThat(MAPPER.readTree(coverage.out()).get("scopes")).extracting(s -> s.get("scope").stringValue())
                .containsExactly("MAIN", "CHAPTER:1", "CHAPTER:43", "TOTAL");
        try (Stream<Path> entries = Files.list(data)) {
            assertThat(entries).as("nothing is created beside the input").containsExactly(input);
        }
    }

    @Test
    void buildsMemoryAndLooksUpTheSynthesisFixture(@TempDir Path data) throws Exception {
        Path input = SynthesisFixture.base().patch("memory").buildIn(data);
        String workspace = workDir.resolve("ws").toString();
        assertThat(run(IMPORT, "--adapter", "synthesis", DATASET, "synthesis-fixture", "--input", input.toString(),
                "--workspace", workspace).exitCode()).isZero();

        Result build = run("memory", "build", DATASET, "synthesis-fixture", "--workspace", workspace, JSON);
        Result lookup = run("memory", "lookup", DATASET, "synthesis-fixture", "--workspace", workspace, JSON);

        assertThat(build.exitCode()).isZero();
        assertThat(build.err()).isEmpty();
        assertThat(MAPPER.readTree(build.out()).get("added").longValue()).isPositive();
        assertThat(lookup.exitCode()).isZero();
        assertThat(lookup.err()).isEmpty();
        JsonNode report = MAPPER.readTree(lookup.out());
        assertThat(report.get("revision").longValue()).isEqualTo(1);
        assertThat(report.get("selected").longValue()).isPositive();
        assertThat(report.get("notice").stringValue()).contains("not a human review");
    }

    @Test
    void previewsAndCreatesAPlanOnTheSynthesisFixture(@TempDir Path data) throws Exception {
        Path input = SynthesisFixture.base().patch("memory").buildIn(data);
        String workspace = workDir.resolve("ws").toString();
        String profile = Path.of("examples/estimate-profile.example.json").toAbsolutePath().toString();
        assertThat(run(IMPORT, "--adapter", "synthesis", DATASET, "synthesis-fixture", "--input", input.toString(),
                "--workspace", workspace).exitCode()).isZero();
        assertThat(run("memory", "build", DATASET, "synthesis-fixture", "--workspace", workspace).exitCode())
                .isZero();

        Result preview = run("plan", "preview", DATASET, "synthesis-fixture", "--workspace", workspace,
                "--profile", profile, JSON);
        Result created = run("plan", "create", DATASET, "synthesis-fixture", "--workspace", workspace,
                "--profile", profile, JSON);

        assertThat(preview.exitCode()).as(preview.err()).isZero();
        assertThat(preview.err()).isEmpty();
        JsonNode plan = MAPPER.readTree(preview.out()).get("plan");
        assertThat(plan.get("reportFormat").stringValue()).isEqualTo("tp-report-v1");
        assertThat(plan.get("estimate").get("profileNote").stringValue()).contains("FICTITIOUS");
        assertThat(created.exitCode()).as(created.err()).isZero();
        assertThat(created.err()).isEmpty();
        JsonNode summary = MAPPER.readTree(created.out());
        assertThat(summary.get("status").stringValue()).isEqualTo("CREATED");
        assertThat(summary.get("plan").get("planDigest")).isEqualTo(plan.get("planDigest"));
    }

    @Test
    void providerPreviewHelpCreatesNothing() throws Exception {
        Result result = run(PROVIDER, "preview", HELP);

        assertThat(result.exitCode()).isZero();
        assertThat(result.out()).startsWith("Usage: repertory provider preview");
        assertThat(result.err()).isEmpty();
        assertWorkDirEmpty();
    }

    @Test
    void providerCommandsRunOfflineAndReadNoCredential(@TempDir Path data) throws Exception {
        Path input = SynthesisFixture.base().buildIn(data);
        String workspace = workDir.resolve("ws").toString();
        String settings = Path.of("examples/provider-settings.example.json").toAbsolutePath().toString();
        assertThat(run(IMPORT, "--adapter", "synthesis", DATASET, "synthesis", "--input", input.toString(),
                "--workspace", workspace, "--rights", "external-processing=permitted").exitCode()).isZero();
        assertThat(run("plan", "create", DATASET, "synthesis", "--workspace", workspace, JSON).exitCode()).isZero();
        Map<String, String> sentinels = Map.of("DEEPL_AUTH_KEY", CREDENTIAL_SENTINEL, "OPENAI_API_KEY",
                CREDENTIAL_SENTINEL);

        Result list = run(sentinels, NO_NETWORK, PROVIDER, "list", "--settings", settings);
        Result json = run(sentinels, NO_NETWORK, PROVIDER, "list", "--settings", settings, JSON);
        Result preview = run(sentinels, NO_NETWORK, PROVIDER, "preview", "--plan", "1", "--provider", "deepl",
                "--settings", settings, "--workspace", workspace, "--show-payload");

        for (Result result : List.of(list, json, preview)) {
            assertThat(result.exitCode()).as(result.err()).isZero();
            assertThat(result.err()).isEmpty();
            assertThat(result.out() + result.err()).doesNotContain(CREDENTIAL_SENTINEL);
        }
        assertThat(MAPPER.readTree(json.out()).get("providers")).hasSize(3);
        assertThat(preview.out()).contains("Requests: ", "payload: ");
    }

    @Test
    void mockRunStatusAndExportAreOfflineAndRedacted() throws Exception {
        String workspace = workDir.resolve("ws").toString();
        String input = Path.of("examples/rubrics.jsonl").toAbsolutePath().toString();
        String output = workDir.resolve("results.jsonl").toString();
        assertThat(run(IMPORT, "--adapter", "jsonl", DATASET, "synthetic-en", "--input", input, "--workspace",
                workspace, "--rights", "external-processing=permitted").exitCode()).isZero();
        assertThat(run("plan", "create", DATASET, "synthetic-en", "--workspace", workspace, JSON).exitCode())
                .isZero();
        Map<String, String> sentinels = Map.of("DEEPL_AUTH_KEY", CREDENTIAL_SENTINEL, "OPENAI_API_KEY",
                CREDENTIAL_SENTINEL);

        Result started = run(sentinels, NO_NETWORK, "run", "start", "--plan", "1", "--provider", "mock",
                "--workspace", workspace, JSON);
        Result status = run(sentinels, NO_NETWORK, "run", "status", "--run", "1", "--workspace", workspace,
                JSON);
        Result exported = run(sentinels, NO_NETWORK, "run", "export", "--run", "1", "--output", output,
                "--workspace", workspace, JSON);
        Result resumed = run(sentinels, NO_NETWORK, "run", "resume", "--run", "1", "--workspace", workspace,
                JSON);

        for (Result result : List.of(started, status, exported, resumed)) {
            assertThat(result.exitCode()).as(result.err()).isZero();
            assertThat(result.out()).doesNotContain(CREDENTIAL_SENTINEL, "Head", "Pain", "Stitching",
                    "MOCK[");
            assertThat(result.err()).doesNotContain(CREDENTIAL_SENTINEL, "Head", "Pain", "Stitching",
                    "MOCK[");
        }
        assertThat(status.err()).isEmpty();
        assertThat(exported.err()).isEmpty();
        assertThat(resumed.err()).isEmpty();
        assertThat(started.err()).contains("repertory: run 1 executing");
        assertThat(MAPPER.readTree(started.out()).get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(MAPPER.readTree(status.out()).get("state").stringValue()).isEqualTo("COMPLETED");
        assertThat(MAPPER.readTree(exported.out()).get("exported").intValue()).isEqualTo(3);
        assertThat(MAPPER.readTree(exported.out()).get("notice").stringValue())
                .contains("must not be redistributed");
        assertThat(MAPPER.readTree(resumed.out()).get("dispatched").intValue()).isZero();
        assertThat(Files.readAllLines(Path.of(output))).hasSize(3).allSatisfy(line -> assertThat(line)
                .startsWith("{\"format\":\"repertory-run-export-v1\",").contains("\"nativeId\":\"r"));
    }

    @Test
    void rejectedInputExitsThree() throws Exception {
        String input = Path.of("src/test/resources/fixtures/jsonl/error-wrong-type.jsonl").toAbsolutePath().toString();

        Result result = run(IMPORT, "--adapter", "jsonl", DATASET, "demo", "--input", input, "--workspace",
                workDir.resolve("ws").toString());

        assertThat(result.exitCode()).isEqualTo(3);
        assertThat(result.out()).isEmpty();
        assertThat(result.err().strip()).isEqualTo("repertory: line 1: field level has a wrong value type");
    }
}
