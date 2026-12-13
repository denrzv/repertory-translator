package com.github.denrzv.repertorytranslator.adapter.in.source.synthesis;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.memory.LookupReport;
import com.github.denrzv.repertorytranslator.application.memory.WorkingScope;
import com.github.denrzv.repertorytranslator.application.planning.PlanQueries;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.domain.estimate.CostLine;
import com.github.denrzv.repertorytranslator.domain.estimate.Estimate;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateItem;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.Estimator;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseDecision;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Planning on the real snapshot (translation-planning task 9.1, design D11). The snapshot keeps its actual
 * recorded rights, so every estimate uses the documented estimation hypothesis and no plan is dispatchable. Every
 * amount comes from the fictitious example profile. Prints counts, amounts and timings only, never row content,
 * and sets no performance thresholds.
 */
final class SynthesisPlanningEvidence {

    static final Path PROFILE = Path.of("examples/estimate-profile.example.json");
    private static final String DATASET = "synthesis";
    private static final String FICTITIOUS = "FICTITIOUS PROFILE PRICE";
    private static final String STAGES = "stages";
    private static final String COMPLETE = "complete";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final List<Integer> PREFIXES = List.of(100, 1_000, 5_000);

    private SynthesisPlanningEvidence() {
    }

    private static PlanService service() {
        return new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec());
    }

    private static PlanRequest request(Path workspace, PlanRequest.Filters filters, boolean memoryOnly) {
        return new PlanRequest(DATASET, null, filters, null, memoryOnly, null, null, null, null, PROFILE, null,
                workspace);
    }

    static void run(Path workspace, ImportResult imported, LookupReport lookup) throws IOException, SQLException {
        System.err.println("planning: rights as recorded (externalProcessing="
                + imported.snapshot().registration().rights().externalProcessing()
                + "); every amount below is a " + FICTITIOUS + "; no actual provider price was used");
        PlanRequest main = request(workspace, PlanRequest.Filters.none(false), false);

        resetPeaks();
        long start = System.nanoTime();
        PlanService.Rendered preview = service().preview(main);
        Duration previewDuration = Duration.ofNanos(System.nanoTime() - start);
        long previewHeap = peakHeap();
        JsonNode report = MAPPER.readTree(preview.reportJson());
        printMain(report, previewDuration, previewHeap);
        assertMain(workspace, imported, report, lookup);

        PlanService.Analysis analysis = service().analyze(main);
        prefixes(analysis);

        memoryOnly(workspace);
        sleep(workspace, imported);
        create(workspace, main, preview.digest());
    }

    private static void printMain(JsonNode report, Duration duration, long heap) {
        JsonNode selection = report.get("selection");
        JsonNode routes = report.get("routes");
        JsonNode estimate = report.get("estimate");
        JsonNode first = report.get("firstRound");
        System.err.printf("plan preview (main scope, fill-missing): selected=%d scheduled=%d preserved=%d"
                + " excluded=%d excludedByReason=%s%n", selection.get("selected").longValue(),
                selection.get("scheduled").longValue(), selection.get("preserved").longValue(),
                selection.get("excluded").longValue(), selection.get("excludedByReason"));
        System.err.printf("  routes=%s byMemoryDecision=%s units=%d effectiveInputs=%d hintsTransmitted=%d"
                + " hintsExcludedByRights=%d%n", routes.get("byRoute"), routes.get("byMemoryDecision"),
                routes.get("units").longValue(), routes.get("effectiveInputs").longValue(),
                routes.get("hintsTransmitted").longValue(), routes.get("hintsExcludedByRights").longValue());
        System.err.printf("  provider volumes=%s requests=%s%n", estimate.get("volumes").get("provider"),
                estimate.get("requests"));
        System.err.printf("  first round: items=%d sourceCodePoints=%d (discovery 851) summedCredit=%d"
                + " (discovery 6,864 paths)%n", first.get("items").longValue(),
                first.get("sourceCodePoints").longValue(), first.get("summedCredit").longValue());
        for (JsonNode stage : report.get("paths").get(STAGES)) {
            System.err.printf("  stage %s=%d remedyLinked=%s basis=%s%n", stage.get("stage").stringValue(),
                    stage.get(COMPLETE).longValue(), stage.get("remedyLinkedComplete"),
                    stage.get("basis").stringValue());
        }
        System.err.printf("  dispatchable=%s reason=%s hypothesis=%s%n",
                report.get("eligibility").get("dispatchable"), report.get("eligibility").get("dispatchBlockReason"),
                estimate.get("dispatchHypothesis"));
        System.err.printf("  estimate totals (%s): %s%n", FICTITIOUS, estimate.get("totals"));
        System.err.printf("  preview duration=%dms peak heap=%d MiB%n", duration.toMillis(), heap >> 20);
    }

    private static void assertMain(Path workspace, ImportResult imported, JsonNode report, LookupReport lookup) {
        JsonNode s = report.get("selection");
        assertThat(s.get("scheduled").longValue() + s.get("preserved").longValue() + s.get("excluded").longValue())
                .isEqualTo(s.get("selected").longValue());
        assertThat(report.get("routes").get("byRoute").get(Route.MEMORY.name()).longValue())
                .as("MEMORY items equal the REUSABLE lookups at the same revision")
                .isEqualTo(lookup.byDecision().getOrDefault(ReuseDecision.REUSABLE, 0L));
        long excludedGaps;
        try (PlanQueries queries = TestMemory.STORAGE.openPlanForRead(workspace)) {
            excludedGaps = queries.planRows(imported.snapshot().ref()).stream()
                    .filter(r -> WorkingScope.includes(r.scope(), false) && r.gap())
                    .filter(r -> r.quarantined() || r.kind() == PathKind.UNRESOLVED).count();
        }
        JsonNode labels = report.get("paths").get("labels");
        assertThat(labels.get("scheduledGaps").longValue()).as("scheduled gaps = coverage gaps - quarantined gaps")
                .isEqualTo(lookup.selected() - excludedGaps);
        assertThat(report.get("eligibility").get("dispatchable").booleanValue()).isFalse();
        System.err.printf("  coverage gaps=%d quarantinedOrUnresolvedGaps=%d scheduledGaps=%d%n",
                lookup.selected(), excludedGaps, labels.get("scheduledGaps").longValue());
    }

    /** The first N provider items in plan order: projected complete paths, volumes and translation cost. */
    private static void prefixes(PlanService.Analysis analysis) {
        EstimateProfile profile = new JsonProfileReader().read(PROFILE).profile();
        List<Integer> providerPositions = new ArrayList<>();
        for (int i = 0; i < analysis.items().size(); i++) {
            if (analysis.items().get(i).route() == Route.PROVIDER) {
                providerPositions.add(i);
            }
        }
        for (int n : PREFIXES) {
            if (providerPositions.size() < n) {
                System.err.printf("prefix %d: only %d provider items%n", n, providerPositions.size());
                continue;
            }
            List<EstimateItem> prefix = providerPositions.subList(0, n).stream().map(analysis.items()::get)
                    .toList();
            int round = analysis.rounds().get(providerPositions.get(n - 1));
            Estimate estimate = Estimator.estimate(prefix, profile, false);
            Estimate.Volumes v = estimate.provider();
            System.err.printf("prefix %d provider items: rounds 1-%d projectedCompletePaths=%d (current %d)"
                    + " items=%d effectiveInputs=%d codePoints source=%d contextPerGroup=%d glossary=%d hints=%d"
                    + " output=%s requests=%s%n", n, round, analysis.completeAfterRound().get(round),
                    analysis.currentComplete(), v.items(), v.effectiveInputs(), v.source(), v.contextPerGroup(),
                    v.glossary(), v.hints(), v.output(), estimate.requests().requests());
            for (CostLine line : estimate.lines()) {
                if (line.operation().equals("translation")) {
                    System.err.printf("  translation %s: %s %s %s [%s]%n", line.scenario(), line.state(),
                            line.currency(), line.cost() == null ? "-" : line.cost().text(), FICTITIOUS);
                }
            }
        }
    }

    private static void memoryOnly(Path workspace) {
        long start = System.nanoTime();
        JsonNode report = MAPPER.readTree(service().preview(request(workspace, PlanRequest.Filters.none(false),
                true)).reportJson());
        JsonNode stages = report.get("paths").get(STAGES);
        System.err.printf("memory-only preview: stages=%d/%d/%d hypothetical=%d duration=%dms%n",
                stages.get(0).get(COMPLETE).longValue(), stages.get(1).get(COMPLETE).longValue(),
                stages.get(2).get(COMPLETE).longValue(),
                report.get("paths").get("hypothetical").get(COMPLETE).longValue(),
                Duration.ofNanos(System.nanoTime() - start).toMillis());
        assertThat(stages.get(2).get(COMPLETE)).as("AFTER_PLAN = AFTER_MEMORY").isEqualTo(stages.get(1).get(COMPLETE));
        for (JsonNode line : report.get("estimate").get("lines")) {
            assertThat(line.get("state").stringValue()).isEqualTo(CostLine.State.ZERO_NO_OPERATIONS.name());
        }
    }

    private static void sleep(Path workspace, ImportResult imported) throws SQLException {
        List<String> ids = TestImports.rows(workspace, "SELECT c.native_id FROM source_chapter c"
                + " JOIN dataset_snapshot s ON s.snapshot_id = c.snapshot_id WHERE lower(c.name) = 'sleep'");
        if (ids.size() != 1) {
            System.err.printf("Sleep chapter: %d chapters named Sleep; skipped%n", ids.size());
            return;
        }
        PlanRequest.Filters filters = new PlanRequest.Filters(false, ids, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of());
        JsonNode report = MAPPER.readTree(service().preview(request(workspace, filters, false)).reportJson());
        System.err.printf("Sleep preview (chapter %s): scheduled=%d (discovery 587 gaps) sourceCodePoints=%d"
                + " (discovery 9,206) snapshot=%s%n", ids.getFirst(), report.get("selection").get("scheduled")
                .longValue(), report.get("estimate").get("volumes").get("provider").get("codePoints").get("SOURCE")
                .longValue(), imported.snapshot().ref().dataset().value());
    }

    private static void create(Path workspace, PlanRequest main, String digest) throws IOException {
        long before = workspaceBytes(workspace);
        long start = System.nanoTime();
        PlanService.Created created = service().create(main);
        Duration duration = Duration.ofNanos(System.nanoTime() - start);
        long after = workspaceBytes(workspace);
        PlanService.Created again = service().create(main);
        System.err.printf("plan create: status=%s items=%d duration=%dms workspace growth=%d MiB; repeated=%s%n",
                created.status(), created.plan().items(), duration.toMillis(), (after - before) >> 20,
                again.status());
        assertThat(created.status()).isEqualTo(PlanService.CREATED);
        assertThat(created.plan().digest()).isEqualTo(digest);
        assertThat(again.status()).isEqualTo(PlanService.ALREADY_PLANNED);
    }

    private static long workspaceBytes(Path workspace) throws IOException {
        long bytes = 0;
        try (Stream<Path> files = Files.list(workspace)) {
            for (Path file : files.filter(f -> f.getFileName().toString().startsWith("workspace.sqlite")).toList()) {
                bytes += Files.size(file);
            }
        }
        return bytes;
    }

    private static void resetPeaks() {
        ManagementFactory.getMemoryPoolMXBeans().forEach(MemoryPoolMXBean::resetPeakUsage);
    }

    private static long peakHeap() {
        return ManagementFactory.getMemoryPoolMXBeans().stream().filter(pool -> pool.getType() == MemoryType.HEAP)
                .mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
    }
}
