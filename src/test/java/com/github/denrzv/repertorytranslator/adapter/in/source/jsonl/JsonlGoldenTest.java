package com.github.denrzv.repertorytranslator.adapter.in.source.jsonl;

import static com.github.denrzv.repertorytranslator.support.TestImports.importFile;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Golden counts and digests of the JSONL fixtures, documented in {@code fixtures/README.md}. */
class JsonlGoldenTest {

    @TempDir
    Path dir;

    @ParameterizedTest
    @CsvSource({
        "examples/rubrics.jsonl, synthetic-tree, 3, 6, 0, 0, 257e9b1a63f3fc1a92f8ef8a42f6ae34235f113b79c182ecee59e0b84a7c823c, b1d663bcb9da551f93379dee6bd799885894081828734348f64a3a70ac1c56a5",
        "examples/rubrics.jsonl, synthetic-flat, 1, 8, 0, 0, 257e9b1a63f3fc1a92f8ef8a42f6ae34235f113b79c182ecee59e0b84a7c823c, fd6a57969c1d671e2607f7d238b91e4a46f12bb5623c20d32c2319e64c04298d",
        "src/test/resources/fixtures/jsonl/tree.jsonl, demo, 4, 0, 0, 0, d61747a8910e1ce7327488f9dd0a6fa2dd0f96cff2acf7e32abe0672960c3a9e, b26b550603578c6aed328859b72b3a25873540beaf8d9a635023332a959f5df5",
        "src/test/resources/fixtures/jsonl/children-first.jsonl, demo, 3, 0, 0, 0, 1a44f584b7ceada30b2b53f08051928984b27f7cb4ad93a425a48eec976e6832, 201ff3056f66b766306788fc9e1518f23a19c12ac7ac3cb94fb4c7cc2746dd7e",
        "src/test/resources/fixtures/jsonl/flat.jsonl, demo, 2, 0, 0, 0, a19c2eb8e89b0a4999dc78e41f65143f380fad69f296d1ce7059bc16a4301dfa, 5ee58187a06172d7bed58cea711646dc040bd89bd33529b2cf99f0f7984c7845",
        "src/test/resources/fixtures/jsonl/anomalies.jsonl, demo, 7, 0, 4, 6, e46d36b36536796de687b66692a7cde98999f8270a68c42f7084c33bb0fdf7c5, 5e8414b12bb7480d9587ea683ec29e68ff5359ed6feb92967176bb0630f8e6bb"
    })
    void goldenValues(String file, String dataset, long rows, long others, long anomalies, long quarantined,
            String inputDigest, String contentDigest) {
        ImportResult first = importFile("jsonl", dataset, Path.of(file), dir.resolve("ws1"));
        ImportResult second = importFile("jsonl", dataset, Path.of(file), dir.resolve("ws2"));

        assertThat(first.snapshot().counts().rubrics()).isEqualTo(rows);
        assertThat(first.snapshot().counts().otherDatasetRecords()).isEqualTo(others);
        assertThat(first.snapshot().counts().anomaliesByType().values().stream().mapToLong(Long::longValue).sum())
                .isEqualTo(anomalies);
        assertThat(first.snapshot().counts().quarantined().rows()).isEqualTo(quarantined);
        assertThat(second.snapshot().source().contentDigest()).isEqualTo(first.snapshot().source().contentDigest());
        assertThat(first.snapshot().input().sha256()).isEqualTo(inputDigest);
        assertThat(first.snapshot().source().contentDigest()).isEqualTo(contentDigest);
    }
}
