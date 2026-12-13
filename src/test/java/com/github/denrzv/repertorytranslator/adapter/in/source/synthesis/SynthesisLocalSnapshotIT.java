package com.github.denrzv.repertorytranslator.adapter.in.source.synthesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.github.denrzv.repertorytranslator.application.coverage.CoverageReport;
import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotCounts;
import com.github.denrzv.repertorytranslator.domain.coverage.ScopeCoverage;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.application.glossary.CandidateReport;
import com.github.denrzv.repertorytranslator.application.glossary.CandidateRequest;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryCandidateService;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.memory.BuildResult;
import com.github.denrzv.repertorytranslator.application.memory.LookupReport;
import com.github.denrzv.repertorytranslator.application.memory.LookupRequest;
import com.github.denrzv.repertorytranslator.application.memory.LookupService;
import com.github.denrzv.repertorytranslator.application.memory.StatusReport;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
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

            memoryOnTheRealSnapshot(input, workspace, result, main);
        } finally {
            try (Stream<Path> paths = Files.walk(workspace)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    /**
     * Translation memory on the real snapshot (task 7.3): build, status, lookup over all default-scope gaps and
     * glossary candidates. Prints counts, timings, peak heap and workspace size only; sets no performance
     * thresholds. Source integrity: the input digest and the snapshot content digest are unchanged afterwards.
     */
    private static void memoryOnTheRealSnapshot(Path input, Path workspace, ImportResult imported,
            ScopeCoverage main) throws IOException {
        String inputSha = InputFingerprinter.standard().fingerprint(input).sha256();

        resetPeaks();
        long start = System.nanoTime();
        BuildResult build = TestMemory.build("synthesis", workspace);
        Duration buildDuration = Duration.ofNanos(System.nanoTime() - start);
        long buildHeap = peakHeap();
        StatusReport status = TestMemory.status(workspace);

        resetPeaks();
        start = System.nanoTime();
        long[] streamed = {0};
        LookupReport lookup = new LookupService(TestMemory.STORAGE).lookup(new LookupRequest("synthesis", null, null,
                false, false, List.of(), workspace), row -> streamed[0]++);
        Duration lookupDuration = Duration.ofNanos(System.nanoTime() - start);
        long lookupHeap = peakHeap();

        start = System.nanoTime();
        CandidateReport candidates = new GlossaryCandidateService(TestMemory.STORAGE, TestMemory.STORAGE)
                .candidates(new CandidateRequest("synthesis", null, false, 3, 3, 200, workspace));
        Duration candidateDuration = Duration.ofNanos(System.nanoTime() - start);
        long withForms = candidates.candidates().stream().filter(c -> !c.forms().isEmpty()).count();

        long workspaceBytes = 0;
        try (Stream<Path> files = Files.list(workspace)) {
            for (Path file : files.filter(f -> f.getFileName().toString().startsWith("workspace.sqlite")).toList()) {
                workspaceBytes += Files.size(file);
            }
        }
        List<String> digests = rows(workspace, "SELECT content_digest FROM dataset_snapshot");

        System.err.printf("memory build: revision=%d added=%d skippedLabels=%d flagged=%s byUpstreamClass=%s"
                + " duration=%dms peak heap=%d MiB%n", build.revision(), build.counts().added(),
                build.counts().skipped(), build.counts().flagged(), build.counts().byClass(), buildDuration.toMillis(),
                buildHeap >> 20);
        System.err.printf("memory status: evidence=%d byStatus=%s byFlag=%s byUpstreamClass=%s byScope=%s%n",
                status.evidence(), status.byStatus(), status.byFlag(), status.byClass(), status.byScope());
        System.err.printf("memory lookup: selected=%d byDecision=%s byTier=%s duration=%dms peak heap=%d MiB%n",
                lookup.selected(), lookup.byDecision(), lookup.byTier(), lookupDuration.toMillis(), lookupHeap >> 20);
        System.err.printf("glossary candidates: reported=%d withObservedForms=%d stopWords=%s duration=%dms%n",
                candidates.candidates().size(), withForms, candidates.stopWords(), candidateDuration.toMillis());
        System.err.printf("workspace size=%d MiB (%d bytes)%n", workspaceBytes >> 20, workspaceBytes);

        assertThat(build.published()).isTrue();
        assertThat(status.evidence()).isEqualTo(build.counts().added());
        assertThat(lookup.selected()).as("every main-scope gap is looked up").isEqualTo(main.labels().gaps())
                .isEqualTo(55_318);
        assertThat(streamed[0]).isEqualTo(lookup.selected());
        assertThat(lookup.byDecision().values().stream().mapToLong(Long::longValue).sum())
                .isEqualTo(lookup.selected());
        assertThat(InputFingerprinter.standard().fingerprint(input).sha256()).isEqualTo(inputSha)
                .isEqualTo(imported.snapshot().input().sha256());
        assertThat(digests).containsExactly(imported.snapshot().source().contentDigest());

        try {
            SynthesisPlanningEvidence.run(workspace, imported, lookup);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        assertThat(InputFingerprinter.standard().fingerprint(input).sha256()).as("input unchanged after planning")
                .isEqualTo(inputSha);
        assertThat(rows(workspace, "SELECT content_digest FROM dataset_snapshot"))
                .containsExactly(imported.snapshot().source().contentDigest());
    }

    private static List<String> rows(Path workspace, String sql) {
        try {
            return TestImports.rows(workspace, sql);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void resetPeaks() {
        ManagementFactory.getMemoryPoolMXBeans().forEach(MemoryPoolMXBean::resetPeakUsage);
    }

    private static long peakHeap() {
        return ManagementFactory.getMemoryPoolMXBeans().stream().filter(pool -> pool.getType() == MemoryType.HEAP)
                .mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
    }
}
