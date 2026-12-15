package com.github.denrzv.repertorytranslator.adapter.in.source.oorep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Opt-in check against a real local OOREP projection, enabled only by
 * {@code -Drepertory.oorep.snapshot=<path>}. The workspace is a temporary directory outside the repository and is
 * deleted afterwards. Only counts, digests and duration are printed, never rubric text.
 */
class OorepLocalSnapshotIT {

    static final String PROPERTY = "repertory.oorep.snapshot";
    static final String DATASET = "publicum";

    private static final String ROW_ANOMALIES = "SELECT count(*) FROM import_anomaly WHERE type IN ("
            + "'DUPLICATE_NATIVE_ID','MISSING_PARENT','AMBIGUOUS_PARENT','PARENT_OUT_OF_SCOPE',"
            + "'LEVEL_MISMATCH','CHAPTER_MISMATCH')";

    @Test
    void importsTheInspectedPublicumSnapshotWithTheDocumentedCounts() throws IOException {
        String configured = System.getProperty(PROPERTY, "");
        assumeTrue(!configured.isBlank(), "no local OOREP snapshot configured; set -D" + PROPERTY + "=<path>");
        Path input = Path.of(configured).toAbsolutePath();
        Path workspace = Files.createTempDirectory("repertory-oorep-it");
        try {
            long start = System.nanoTime();
            ImportResult result = TestImports.importFile(OorepSourceReader.ADAPTER_ID, DATASET, input, workspace);
            Duration duration = Duration.ofNanos(System.nanoTime() - start);

            long rows = count(workspace, "SELECT count(*) FROM source_rubric");
            long distinctTexts = count(workspace, "SELECT count(DISTINCT source_text) FROM source_rubric");
            long links = count(workspace, "SELECT count(*) FROM source_remedy_link");
            long missingReferenceLinks = count(workspace,
                    "SELECT count(*) FROM source_remedy_link WHERE resolution = 'MISSING'");
            long missingReferenceAnomalies = count(workspace,
                    "SELECT count(*) FROM import_anomaly WHERE type = 'MISSING_REFERENCE'");
            long rowsWithoutLinks = count(workspace, "SELECT count(*) FROM source_rubric r WHERE NOT EXISTS ("
                    + "SELECT 1 FROM source_remedy_link l WHERE l.snapshot_id = r.snapshot_id"
                    + " AND l.resolved_row_key = r.row_key)");
            long extraRepeatedLinks = count(workspace, "SELECT COALESCE(SUM(n - 1), 0) FROM ("
                    + "SELECT count(*) AS n FROM source_remedy_link"
                    + " GROUP BY rubric_native_id, remedy_native_id, grade)");
            long remedies = count(workspace,
                    "SELECT count(*) FROM source_reference_record WHERE table_name = 'remedy'");
            long rowAnomalies = count(workspace, ROW_ANOMALIES);
            long quarantinedRows = count(workspace,
                    "SELECT count(*) FROM rubric_path WHERE eligibility <> 'ELIGIBLE'");
            long suppliedLabels = count(workspace, "SELECT count(*) FROM source_rubric WHERE supplied_ru IS NOT NULL"
                    + " OR supplied_comment_ru IS NOT NULL OR supplied_ru_source IS NOT NULL");
            List<String> languages = TestImports.rowsUnchecked(workspace,
                    "SELECT source_language FROM dataset_snapshot");
            String language = languages.isEmpty() ? null : languages.getFirst();

            System.err.printf("oorep snapshot: publicum rows=%d distinctTexts=%d links=%d missingReferenceLinks=%d"
                    + " missingReferenceAnomalies=%d rowsWithoutLinks=%d extraRepeatedLinks=%d remedies=%d"
                    + " rowAnomalies=%d quarantinedRows=%d suppliedLabels=%d language=%s%n", rows, distinctTexts,
                    links, missingReferenceLinks, missingReferenceAnomalies, rowsWithoutLinks, extraRepeatedLinks,
                    remedies, rowAnomalies, quarantinedRows, suppliedLabels, language);
            System.err.printf("input sha256=%s content digest=%s duration=%dms%n",
                    result.snapshot().input().sha256(), result.snapshot().source().contentDigest(),
                    duration.toMillis());

            assertThat(result.snapshot().ref().toString()).startsWith("publicum:oorep:1:");
            assertThat(rows).isEqualTo(74_667);
            assertThat(distinctTexts).isEqualTo(74_666);
            assertThat(links).isEqualTo(735_566);
            assertThat(missingReferenceLinks).isEqualTo(66);
            assertThat(missingReferenceAnomalies).isEqualTo(66);
            assertThat(rowsWithoutLinks).isEqualTo(185);
            assertThat(extraRepeatedLinks).isEqualTo(27);
            assertThat(remedies).isEqualTo(2_432);
            assertThat(rowAnomalies).isZero();
            assertThat(quarantinedRows).isZero();
            assertThat(suppliedLabels).isZero();
            assertThat(language).isEqualTo("en");
        } finally {
            try (Stream<Path> paths = Files.walk(workspace)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    private static long count(Path workspace, String sql) {
        return Long.parseLong(TestImports.rowsUnchecked(workspace, sql).getFirst());
    }
}
