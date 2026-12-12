package com.github.denrzv.repertorytranslator.adapter.in.source.synthesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.github.denrzv.repertorytranslator.application.coverage.CoverageReport;
import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotCounts;
import com.github.denrzv.repertorytranslator.domain.coverage.ScopeCoverage;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Opt-in check against a real local Synthesis snapshot, enabled only by
 * {@code -Drepertory.synthesis.snapshot=<path>}. The workspace is a temporary directory outside the repository and is
 * deleted afterwards. Only counts, digests, duration and peak heap are printed, never record content.
 */
class SynthesisLocalSnapshotIT {

    static final String PROPERTY = "repertory.synthesis.snapshot";

    @Test
    void importsTheInspectedSnapshotWithTheDocumentedCounts() throws IOException {
        String configured = System.getProperty(PROPERTY, "");
        assumeTrue(!configured.isBlank(), "no local Synthesis snapshot configured; set -D" + PROPERTY + "=<path>");
        Path input = Path.of(configured).toAbsolutePath();
        Path workspace = Files.createTempDirectory("repertory-synthesis-it");
        try {
            ManagementFactory.getMemoryPoolMXBeans().forEach(MemoryPoolMXBean::resetPeakUsage);
            long start = System.nanoTime();
            ImportResult result = TestImports.importFile(SynthesisSourceReader.ADAPTER_ID, "synthesis", input, workspace);
            CoverageReport report = TestImports.coverage("synthesis", workspace);
            Duration duration = Duration.ofNanos(System.nanoTime() - start);
            long peakHeap = ManagementFactory.getMemoryPoolMXBeans().stream()
                    .filter(pool -> pool.getType() == MemoryType.HEAP)
                    .mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();

            SnapshotCounts counts = result.snapshot().counts();
            ScopeCoverage main = report.scopes().getFirst();
            ScopeCoverage total = report.scopes().getLast();
            System.err.printf("synthesis snapshot: rubrics=%d chapters=%d remedyLinks=%d references=%d"
                    + " anomalies=%s quarantinedRows=%d quarantinedLinks=%d%n", counts.rubrics(), counts.chapters(),
                    counts.remedyLinks(), counts.references(), counts.anomaliesByType(), counts.quarantined().rows(),
                    counts.quarantined().remedyLinks());
            System.err.printf("coverage: main=%s %s total=%s %s%n", main.labels(), main.paths(), total.labels(),
                    total.paths());
            System.err.printf("input sha256=%s content digest=%s duration=%ds peak heap=%d MiB%n",
                    result.snapshot().input().sha256(), result.snapshot().source().contentDigest(),
                    duration.toSeconds(), peakHeap >> 20);

            assertThat(counts.rubrics()).isEqualTo(248_583);
            assertThat(counts.remedyLinks()).isEqualTo(1_787_993);
            assertThat(counts.chapters()).isEqualTo(43);
            assertThat(counts.references()).isEqualTo(2_375 + 956 + 778_351 + 346);
            assertThat(total.labels().rows()).isEqualTo(248_583);
            assertThat(total.labels().supplied()).isEqualTo(182_355);
            assertThat(total.labels().gaps()).isEqualTo(66_228);
            assertThat(main.scope().key()).isEqualTo("MAIN");
            assertThat(main.labels().rows()).isEqualTo(179_041);
            assertThat(main.paths().complete()).isEqualTo(97_989);
            assertThat(counts.anomaliesByType()).containsEntry("DUPLICATE_NATIVE_ID", 1L)
                    .containsEntry("AMBIGUOUS_REFERENCE", 1L).doesNotContainKeys("MISSING_PARENT", "AMBIGUOUS_PARENT",
                            "PARENT_OUT_OF_SCOPE", "LEVEL_MISMATCH", "CHAPTER_MISMATCH");
            assertThat(counts.quarantined().rows()).isGreaterThanOrEqualTo(2);
        } finally {
            try (Stream<Path> paths = Files.walk(workspace)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }
}
