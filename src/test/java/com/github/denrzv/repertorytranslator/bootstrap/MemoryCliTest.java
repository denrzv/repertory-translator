package com.github.denrzv.repertorytranslator.bootstrap;

import static com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.bootstrap.CliCommandsTest.Run;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** In-process tests of the {@code memory} and {@code glossary} command groups through {@link Main#execute}. */
class MemoryCliTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String MEMORY = "memory";
    private static final String GLOSSARY = "glossary";
    private static final String LOOKUP = "lookup";
    private static final String DATASET = "--dataset";
    private static final String WORKSPACE = "--workspace";
    private static final String JSON = "--json";
    private static final String JSONL = "--jsonl";
    private static final String MEM_A = "mem-a";
    private static final String DB = "workspace.sqlite";

    @TempDir
    Path dir;

    private Path ws;

    @BeforeEach
    void setUp() {
        ws = dir.resolve("ws");
    }

    private void memA() {
        TestMemory.importMemoryFixture(MEM_A, ws);
        Run build = run(MEMORY, "build", DATASET, MEM_A, WORKSPACE, ws, JSON);
        assertThat(build.exit()).as(build.err()).isZero();
        assertThat(build.json().get("added").asLong()).isEqualTo(12);
    }

    private Run lookup(Object... extra) {
        List<Object> args = new java.util.ArrayList<>(List.of(MEMORY, LOOKUP, DATASET, MEM_A, WORKSPACE, ws));
        args.addAll(Arrays.asList(extra));
        return run(args.toArray());
    }

    @Test
    void rootHelpListsTheGroups() {
        Run help = run("--help");
        assertThat(help.out()).contains("import", "coverage", MEMORY, GLOSSARY);
    }

    @Test
    void groupHelpListsSubcommands() {
        Run help = run(MEMORY, "--help");
        assertThat(help.exit()).isZero();
        assertThat(help.out()).contains("build", LOOKUP, "status", "evidence", "policy", "export", "import");
        assertThat(run(GLOSSARY, "--help").out()).contains("candidates", "approve", "retire", "list");
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory --help", "memory evidence reject --help", "glossary candidates --help",
        "memory policy set --help", "memory export --help"})
    void nestedHelpCreatesNothing(String command) {
        boolean existed = Files.exists(Path.of("workspace"));
        Run help = run((Object[]) command.split(" "));
        assertThat(help.exit()).isZero();
        assertThat(help.out()).startsWith("Usage:");
        assertThat(help.err()).isEmpty();
        assertThat(Files.exists(Path.of("workspace"))).isEqualTo(existed);
    }

    @ParameterizedTest
    @ValueSource(strings = {MEMORY, GLOSSARY, "memory evidence", "memory policy"})
    void groupWithoutSubcommandIsUsageError(String command) {
        Run group = run((Object[]) command.split(" "));
        assertThat(group.exit()).isEqualTo(2);
        assertThat(group.out()).isEmpty();
        assertThat(group.err()).contains("Usage:");
    }

    @Test
    void jsonAndJsonlTogetherIsUsageError() {
        memA();
        Run both = lookup(JSON, JSONL);
        assertThat(both.exit()).isEqualTo(2);
        assertThat(both.out()).isEmpty();
        assertThat(run(GLOSSARY, "candidates", DATASET, MEM_A, WORKSPACE, ws, JSON, JSONL).exit()).isEqualTo(2);
    }

    @Test
    void statusJson() {
        memA();
        Run status = run(MEMORY, "status", WORKSPACE, ws, JSON);
        assertThat(status.exit()).isZero();
        assertThat(status.err()).isEmpty();
        assertThat(status.json().get("revision").asLong()).isEqualTo(1);
        assertThat(status.json().get("byStatus").get("ACTIVE").asLong()).isPositive();
    }

    @Test
    void lookupOutputsAreDeterministicAndReadOnly() throws IOException {
        memA();
        byte[] before = Files.readAllBytes(ws.resolve(DB));
        Run first = lookup(JSONL);
        Run second = lookup(JSONL);
        assertThat(first.exit()).as(first.err()).isZero();
        assertThat(second.out()).isEqualTo(first.out());
        assertThat(Files.readAllBytes(ws.resolve(DB))).isEqualTo(before);
        List<JsonNode> rows = first.out().lines().map(MAPPER::readTree).toList();
        assertThat(rows).isNotEmpty().allSatisfy(r -> assertThat(r.propertyNames()).contains("rowKey", "nativeId",
                "sourceText", "tier", "decision", "forms", "excluded", "dependencies"));
        assertThat(rows.getFirst().get("rowKey").asString()).isEqualTo("smr");

        Run summary = lookup(JSON);
        JsonNode doc = summary.json();
        assertThat(doc.get("revision").asLong()).isEqualTo(1);
        assertThat(doc.get("keyVersion").asString()).isEqualTo("tm-key-v1");
        assertThat(doc.get("agreementVersion").asString()).isEqualTo("agree-v1");
        assertThat(doc.get("upstreamVersion").asString()).isEqualTo("upstream-v1");
        assertThat(doc.get("snapshot").get("reference").asString()).startsWith("mem-a:");
        assertThat(doc.get("selected").asLong()).isEqualTo(rows.size());
        assertThat(lookup().out()).contains("not a human review");
    }

    @Test
    void snapshotImportReportsTheEvidenceItInvalidates() {
        Path source = dir.resolve("source");
        TestMemory.importMemoryFixture(MEM_A, source, "cross-dataset-reuse=permitted");
        TestMemory.build(MEM_A, source);
        Path bundle = dir.resolve("permitted.jsonl");
        assertThat(run(MEMORY, "export", "--output", bundle, WORKSPACE, source).exit()).isZero();
        assertThat(run(MEMORY, "import", "--input", bundle, WORKSPACE, ws).exit()).isZero();
        Object[] importA = {"import", "--adapter", "jsonl", DATASET, MEM_A, "--input",
            TestMemory.MEMORY.resolve(MEM_A + ".jsonl"), WORKSPACE, ws, JSON};

        Run imported = run(importA);

        assertThat(imported.exit()).as(imported.err()).isZero();
        JsonNode reconciliation = imported.json().get("memoryReconciliation");
        assertThat(reconciliation.get("revision").asLong()).isEqualTo(2);
        assertThat(reconciliation.get("invalidated").asLong()).isEqualTo(12);
        assertThat(run(MEMORY, "status", WORKSPACE, ws, JSON).json().get("byStatus").get("INVALIDATED").asLong())
                .isEqualTo(12);
        Run again = run(importA);
        assertThat(again.json().has("memoryReconciliation")).as("already registered: nothing to reconcile")
                .isFalse();
    }

    @Test
    void jsonlRowsCarryTheirOwnProvenance() {
        memA();
        assertThat(run(MEMORY, "policy", "set", DATASET, MEM_A, "--cap", "text=suggestion", "--reason", "pin",
                WORKSPACE, ws).exit()).isZero();
        String reference = lookup(JSON).json().get("snapshot").get("reference").asString();

        List<JsonNode> rows = lookup(JSONL, "--rows", "all").out().lines().map(MAPPER::readTree).toList();

        assertThat(rows).isNotEmpty().allSatisfy(r -> {
            assertThat(r.get("snapshot").asString()).isEqualTo(reference);
            assertThat(r.get("revision").asLong()).as("default revision is the latest").isEqualTo(2);
            assertThat(r.get("keyVersion").asString()).isEqualTo("tm-key-v1");
            assertThat(r.get("agreementVersion").asString()).isEqualTo("agree-v1");
            assertThat(r.get("upstreamVersion").asString()).isEqualTo("upstream-v1");
            assertThat(r.has("policies")).isTrue();
        });
        assertThat(rows).filteredOn(r -> !r.get("forms").isEmpty() && !r.get("cappedByPolicy").asBoolean())
                .as("uncapped rows with forms still state the policy version in force")
                .isNotEmpty().allSatisfy(r -> assertThat(r.get("policies").get(MEM_A).asInt()).isEqualTo(1));
    }

    @Test
    void lookupUsageErrors() {
        memA();
        Run unknownRow = lookup("--row", "r999999");
        assertThat(unknownRow.exit()).isEqualTo(2);
        assertThat(unknownRow.err()).contains("r999999");
        assertThat(unknownRow.out()).isEmpty();
        Run unknownRevision = lookup("--revision", 999);
        assertThat(unknownRevision.exit()).isEqualTo(2);
        assertThat(unknownRevision.err()).contains("unknown memory revision 999");
    }

    @Test
    void historicalLookupIsByteIdenticalAfterLaterWrites() throws SQLException {
        Path other = dir.resolve("other");
        TestMemory.importMemoryFixture("mem-flat", other);
        TestMemory.build("mem-flat", other);
        Path bundle = dir.resolve("flat.jsonl");
        assertThat(run(MEMORY, "export", "--output", bundle, WORKSPACE, other).exit()).isZero();

        memA();
        String id = TestImports.rows(ws, "SELECT evidence_id FROM memory_evidence WHERE row_key = 'sn'")
                .getFirst();
        assertThat(run(MEMORY, "evidence", "reject", "--evidence", id, "--reason", "first", WORKSPACE, ws).exit())
                .isZero();
        String atTwo = lookup(JSONL).out();
        Run preview = run(MEMORY, "evidence", "reject", "--evidence", id, "--reason", "again", "--preview",
                WORKSPACE, ws, JSON);
        assertThat(preview.json().get("preview").asBoolean()).isTrue();
        assertThat(run(MEMORY, "policy", "set", DATASET, MEM_A, "--cap", "missing=none", "--reason", "trusted",
                WORKSPACE, ws).exit()).isZero();
        Run imported = run(MEMORY, "import", "--input", bundle, WORKSPACE, ws);
        assertThat(imported.exit()).as(imported.err()).isZero();
        assertThat(imported.out()).contains("integrity only");

        assertThat(lookup(JSONL, "--revision", 2).out()).isEqualTo(atTwo);
        assertThat(lookup(JSON).json().get("revision").asLong()).isEqualTo(4);
        assertThat(run(MEMORY, "policy", "list", WORKSPACE, ws, JSON).json().get("policies").size()).isEqualTo(1);
    }

    @Test
    void buildDoesNotCreateAWorkspace() {
        Path missing = dir.resolve("missing");
        Run build = run(MEMORY, "build", DATASET, "demo", WORKSPACE, missing);
        assertThat(build.exit()).isEqualTo(3);
        assertThat(missing).doesNotExist();
    }

    @Test
    void exportAndImportExitCodes() throws IOException {
        memA();
        Path existing = Files.writeString(dir.resolve("out.jsonl"), "theirs");
        Run refused = run(MEMORY, "export", "--output", existing, WORKSPACE, ws);
        assertThat(refused.exit()).isEqualTo(2);
        assertThat(refused.err()).contains("the output exists");
        Path bundle = dir.resolve("memory.jsonl");
        Run exported = run(MEMORY, "export", "--output", bundle, WORKSPACE, ws, JSON);
        assertThat(exported.json().get("notRedistributable").asLong()).isEqualTo(12);
        assertThat(exported.json().get("notice").asString()).contains("must not be redistributed");
        Path tampered = Files.writeString(dir.resolve("t.jsonl"),
                Files.readString(bundle).replaceFirst("\"targetText\":\"Сон\"", "\"targetText\":\"Сны\""));
        Run rejected = run(MEMORY, "import", "--input", tampered, WORKSPACE, dir.resolve("w2"));
        assertThat(rejected.exit()).isEqualTo(3);
        assertThat(rejected.err()).contains("the bundle digest does not match");
    }

    @Test
    void glossaryCommands() throws IOException {
        memA();
        byte[] before = Files.readAllBytes(ws.resolve(DB));
        Run candidates = run(GLOSSARY, "candidates", DATASET, MEM_A, WORKSPACE, ws, "--min-frequency", 2, JSONL);
        assertThat(candidates.exit()).as(candidates.err()).isZero();
        assertThat(candidates.out().lines()).isNotEmpty().allSatisfy(l -> assertThat(MAPPER.readTree(l)
                .has("term")).isTrue());
        assertThat(Files.readAllBytes(ws.resolve(DB))).isEqualTo(before);
        assertThat(run(GLOSSARY, "list", WORKSPACE, ws, JSON).json().get("entries").size()).isZero();

        Object[] approve = {GLOSSARY, "approve", "--source-language", "en", "--target-language", "ru",
            "--source-term", "restless", "--target-term", "беспокойный", WORKSPACE, ws, JSON};
        Run approved = run(approve);
        assertThat(approved.json().get("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.json().get("approvedInVersion").asInt()).isEqualTo(1);
        Run duplicate = run(approve);
        assertThat(duplicate.exit()).isEqualTo(2);
        assertThat(duplicate.err()).contains("retire it first");
        assertThat(run(GLOSSARY, "retire", "--entry", "g1", "--reason", "superseded", WORKSPACE, ws).exit()).isZero();
        assertThat(run(GLOSSARY, "list", "--version", 1, WORKSPACE, ws, JSON).json().get("entries").size())
                .isEqualTo(1);
        assertThat(run(GLOSSARY, "list", WORKSPACE, ws).out()).contains("0 active entries");
    }
}
