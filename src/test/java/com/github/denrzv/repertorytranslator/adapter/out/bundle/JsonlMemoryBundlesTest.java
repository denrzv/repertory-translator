package com.github.denrzv.repertorytranslator.adapter.out.bundle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.interchange.BundleRecord;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.support.Bundles;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class JsonlMemoryBundlesTest {

    @TempDir
    Path directory;

    private Path bundle;
    private final JsonlMemoryBundles bundles = new JsonlMemoryBundles();

    @BeforeEach
    void export() throws SQLException {
        Path workspace = directory.resolve("ws");
        TestMemory.importMemoryFixture("mem-a", workspace);
        TestMemory.build("mem-a", workspace);
        String id = TestImports.rows(workspace, "SELECT evidence_id FROM memory_evidence WHERE row_key = 'snr'")
                .getFirst();
        TestMemory.decide(DecisionKind.REJECT, id, "wrong polarity", false, workspace);
        bundle = directory.resolve("memory.jsonl");
        TestMemory.export(workspace, bundle, null);
    }

    @Test
    void headerRecordsAndTrailer() throws IOException {
        List<String> lines = Files.readAllLines(bundle, StandardCharsets.UTF_8);
        assertThat(lines.getFirst()).isEqualTo("{\"format\":\"repertory-memory-bundle\",\"formatVersion\":1,"
                + "\"keyVersion\":\"tm-key-v1\",\"evidenceIdVersion\":\"tm-evidence-id-v1\","
                + "\"evidenceRule\":\"tm-evidence-v1\",\"upstreamVersion\":\"upstream-v1\","
                + "\"agreementVersion\":\"agree-v1\",\"records\":12}");
        byte[] bytes = Files.readAllBytes(bundle);
        String trailer = lines.getLast();
        int trailerStart = bytes.length - trailer.getBytes(StandardCharsets.UTF_8).length - 1;
        byte[] preceding = java.util.Arrays.copyOf(bytes, trailerStart);
        assertThat(trailer).isEqualTo("{\"records\":12,\"sha256\":\"" + Bundles.sha256(preceding) + "\"}");
        assertThat(new String(bytes, StandardCharsets.UTF_8)).endsWith("}\n").doesNotContain("\r")
                .doesNotContain(directory.toString());
        assertThat(lines.get(1)).contains("\"pathKind\":\"RESOLVED\"", "\"sourceScope\":\"ALL\"",
                "\"upstreamClass\":", "\"rights\":{\"externalProcessing\":\"UNKNOWN\"");
        List<String> ids = new ArrayList<>();
        assertThat(bundles.read(bundle, r -> ids.add(r.evidence().evidenceId()))).isEqualTo(12);
        assertThat(ids).isSorted().doesNotHaveDuplicates();
        assertThat(lines).anySatisfy(l -> assertThat(l).contains("\"decisions\":[{\"kind\":\"REJECT\","
                + "\"reason\":\"wrong polarity\",\"decidedAt\":\"2026-12-12T10:00:00Z\"}]", "\"rowKey\":\"snr\"",
                "\"upstreamTag\":\"7.0 path\""));
    }

    @Test
    void readThenWriteIsByteIdentical() throws IOException {
        List<BundleRecord> records = new ArrayList<>();
        long count = bundles.read(bundle, records::add);
        Path again = directory.resolve("again.jsonl");
        bundles.write(again, count, records::forEach, () -> { });
        assertThat(Files.readAllBytes(again)).isEqualTo(Files.readAllBytes(bundle));
        assertThat(directory.toFile().list()).containsExactlyInAnyOrder("ws", "memory.jsonl", "again.jsonl");
    }

    @Test
    void writeNeverReplacesAFile() throws IOException {
        Path taken = Files.writeString(directory.resolve("taken.jsonl"), "theirs");
        assertThatThrownBy(() -> bundles.write(taken, 0, c -> { }, () -> { })).isInstanceOf(InputRejected.class)
                .hasMessageContaining("the output exists");
        assertThat(Files.readString(taken)).isEqualTo("theirs");
        assertThat(directory.toFile().list()).containsExactlyInAnyOrder("ws", "memory.jsonl", "taken.jsonl");
    }

    @Test
    void byteOrderMarkRejected() throws IOException {
        Path bom = directory.resolve("bom.jsonl");
        byte[] content = Files.readAllBytes(bundle);
        byte[] withBom = new byte[content.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(content, 0, withBom, 3, content.length);
        Files.write(bom, withBom);
        assertRejected(bom, "byte order mark");
    }

    @Test
    void editedTargetTextFailsTheDigest() throws IOException {
        String text = Files.readString(bundle).replaceFirst("\"targetText\":\"Сон\"", "\"targetText\":\"Сны\"");
        assertRejected(Files.writeString(directory.resolve("t.jsonl"), text), "the bundle digest does not match");
    }

    @Test
    void countMismatchRejected() throws IOException {
        List<String> body = Bundles.body(bundle);
        body.removeLast();
        assertRejected(Bundles.reseal(directory.resolve("c.jsonl"), body), "record count does not match");
        assertRejected(Files.writeString(directory.resolve("n.jsonl"),
                Files.readString(bundle).replace("{\"records\":12,", "{\"records\":11,")),
                "record count does not match");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "0|\"formatVersion\":1|\"formatVersion\":2|unsupported bundle format version 2",
        "0|repertory-memory-bundle|other-bundle|unknown format",
        "0|\"evidenceRule\":\"tm-evidence-v1\"|\"evidenceRule\":\"tm-evidence-v9\"|unsupported evidenceRule",
        "0|\"records\":12|\"records\":12,\"extra\":1|unknown field",
        "1|\"origin\":\"SUPPLIED_LABEL\"|\"origin\":\"MODEL_OUTPUT\"|unknown origin",
        "1|\"quality\":\"IMPORTED_UNVERIFIED\"|\"quality\":\"VERIFIED\"|unknown quality",
        "1|\"rowKey\":\"|\"rowKey\":\"x|evidence ID that does not match",
        "1|\"sourceScope\":\"ALL\"|\"sourceScope\":\"ALL\",\"sourceScope\":\"ALL\"|not valid JSON or repeats",
        "1|\"sourceScope\":\"ALL\"|\"sourceScope\":\"ALL\",\"bonus\":true|unknown field",
        "1|\"sourceScope\":\"ALL\",|''|lacks the field sourceScope",
        "1|\"sourceScope\":\"ALL\"|\"sourceScope\":7|sourceScope that is not a string",
        "1|\"rule\":\"tm-evidence-v1\"|\"rule\":\"tm-evidence-v2\"|unknown evidence rule version",
    })
    void strictParsing(int line, String from, String to, String message) throws IOException {
        assertRejected(edit(line, s -> s.replaceFirst(java.util.regex.Pattern.quote(from),
                java.util.regex.Matcher.quoteReplacement(to))), message);
    }

    @Test
    void alteredUpstreamClassRejected() throws IOException {
        int line = lineContaining("\"upstreamClass\":\"TEXT\"");
        assertRejected(edit(line, s -> s.replace("\"upstreamClass\":\"TEXT\"", "\"upstreamClass\":\"PATH\"")),
                "upstream class that does not match its tag");
    }

    @Test
    void duplicateAndUnorderedIdsRejected() throws IOException {
        List<String> body = Bundles.body(bundle);
        body.add(2, body.get(1));
        body.set(0, body.get(0).replace("\"records\":12", "\"records\":13"));
        assertRejected(Bundles.reseal(directory.resolve("d.jsonl"), body), "repeats the evidence ID");
        List<String> swapped = Bundles.body(bundle);
        String first = swapped.get(1);
        swapped.set(1, swapped.get(2));
        swapped.set(2, first);
        assertRejected(Bundles.reseal(directory.resolve("o.jsonl"), swapped), "not in evidence ID order");
    }

    private int lineContaining(String text) throws IOException {
        List<String> body = Bundles.body(bundle);
        for (int i = 1; i < body.size(); i++) {
            if (body.get(i).contains(text)) {
                return i;
            }
        }
        throw new AssertionError("no line contains " + text);
    }

    private Path edit(int line, UnaryOperator<String> edit) throws IOException {
        return Bundles.edited(bundle, directory.resolve("edited.jsonl"), line, edit);
    }

    private void assertRejected(Path file, String message) {
        List<BundleRecord> passed = new ArrayList<>();
        assertThatThrownBy(() -> bundles.read(file, passed::add)).isInstanceOf(InputRejected.class)
                .hasMessageContaining(message);
    }
}
