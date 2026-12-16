package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.planning.PlanQueryService;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.planning.StoredPlan;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code repertory plan}: offline, reproducible translation plans with cost estimates (translation-planning). Only
 * {@code create} writes; no subcommand contacts a provider or reads credentials.
 */
@Command(
        name = "plan",
        mixinStandardHelpOptions = true,
        description = "Preview, create and show offline translation plans with cost estimates. No provider is"
                + " contacted.",
        subcommands = {PlanCommand.Preview.class, PlanCommand.Create.class, PlanCommand.Show.class,
            PlanCommand.ListPlans.class},
        footer = {"", CliOptions.EXIT_CODES})
public final class PlanCommand extends GroupCommand {

    static final String NL = System.lineSeparator();
    private static final String PLAN_MEMBER = "{\"plan\":";

    /** The options shared by {@code preview} and {@code create}. */
    static final class PlanOptions {

        @Option(names = "--dataset", required = true, paramLabel = "<id>", description = CliOptions.DATASET_DESCRIPTION)
        String dataset;

        @Option(names = "--snapshot", paramLabel = "<reference>", description = CliOptions.SNAPSHOT_DESCRIPTION)
        String snapshot;

        @Option(names = "--all-scopes", description = CliOptions.ALL_SCOPES_DESCRIPTION)
        boolean allScopes;

        @Option(names = "--chapter", paramLabel = "<native chapter id>", description = "Select a chapter by its"
                + " native ID; repeatable.")
        List<String> chapters = new ArrayList<>();

        @Option(names = "--subtree", paramLabel = "<row key>", description = "Select a row and every row below it;"
                + " repeatable.")
        List<String> subtrees = new ArrayList<>();

        @Option(names = "--subtree-id", paramLabel = "<native id>", description = "Select a subtree by an"
                + " unambiguous native ID; repeatable.")
        List<String> subtreeIds = new ArrayList<>();

        @Option(names = "--row", paramLabel = "<row key>", description = "Select one row; repeatable.")
        List<String> rows = new ArrayList<>();

        @Option(names = "--id", paramLabel = "<native id>", description = "Select one row by an unambiguous native"
                + " ID; repeatable.")
        List<String> ids = new ArrayList<>();

        @Option(names = "--term", paramLabel = "<words>", description = "Select rows containing the words in order,"
                + " ignoring case (term-match-v1); repeatable.")
        List<String> terms = new ArrayList<>();

        @Option(names = "--state", paramLabel = "missing|supplied", description = "Select by label state;"
                + " repeatable.")
        List<String> states = new ArrayList<>();

        @Option(names = "--memory-decision", paramLabel = "<decision>", description = "Select by memory decision:"
                + " reusable, suggestion, hint, conflict, no-match or quarantined; repeatable.")
        List<String> decisions = new ArrayList<>();

        @Option(names = "--mode", paramLabel = "fill-missing|translate-all", description = "Plan mode (default:"
                + " fill-missing). Supplied labels are never changed.")
        String mode;

        @Option(names = "--memory-only", description = "Plan memory reuse only: no provider dispatch, remote"
                + " verification or fallback.")
        boolean memoryOnly;

        @Option(names = "--priority", paramLabel = "path-coverage|source", description = "Item order (default:"
                + " path-coverage).")
        String priority;

        @Option(names = "--flat-strategy", paramLabel = "path|segments", description = "Flat-path translation"
                + " strategy: whole paths, or derived segments with their parent path as context (default: path).")
        String flatStrategy;

        @Option(names = "--rank-batch-size", paramLabel = "<n>", description = "Items per ranking round, 1 to"
                + " 10000 (default: 100).")
        Integer rankBatchSize;

        @Option(names = "--memory-revision", paramLabel = "<n>", description = "Memory revision to read (default:"
                + " the latest).")
        Long memoryRevision;

        @Option(names = "--glossary-version", paramLabel = "<n>", description = "Glossary version to read"
                + " (default: the latest).")
        Integer glossaryVersion;

        @Option(names = "--profile", paramLabel = "<file>", description = "Local estimate profile with dated prices"
                + " and assumptions.")
        Path profile;

        @Option(names = "--budget", paramLabel = "<CURRENCY>:<amount>", description = "Compare both estimate"
                + " scenarios with this amount; reported only, never enforced.")
        String budget;

        PlanRequest request(Path workspace) {
            PlanRequest.Filters filters = new PlanRequest.Filters(allScopes, chapters, subtrees, subtreeIds, rows,
                    ids, terms, states, decisions);
            return new PlanRequest(dataset, snapshot, filters, mode, memoryOnly, priority, rankBatchSize,
                    memoryRevision, glossaryVersion, profile, budget, workspace, flatStrategy);
        }
    }

    @Command(name = "preview", mixinStandardHelpOptions = true,
            description = "Compute a plan and its estimates without writing anything.",
            footer = {"", CliOptions.EXAMPLES, "  repertory plan preview --dataset synthesis",
                "  repertory plan preview --dataset synthesis --memory-only --json",
                "  repertory plan preview --dataset synthesis --profile estimate-profile.json --budget EUR:100.00",
                "", CliOptions.EXIT_CODES})
    public static final class Preview extends MemoryCommand.WorkspaceCommand {

        @Mixin
        PlanOptions options = new PlanOptions();

        @ArgGroup(exclusive = true, multiplicity = "0..1")
        OutputFormat format;

        public Preview(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            PlanService.Rendered plan = services.plans().preview(options.request(workspace));
            if (format != null && format.jsonl) {
                return lines(plan.itemJsons());
            }
            if (format != null && format.json) {
                return PLAN_MEMBER + plan.reportJson() + "}" + NL;
            }
            return "Plan preview (nothing was stored)" + NL + PlanRenderer.text(plan.reportJson());
        }
    }

    @Command(name = "create", mixinStandardHelpOptions = true,
            description = "Compute a plan and store it, unless an identical plan exists.",
            footer = {"", CliOptions.EXAMPLES, "  repertory plan create --dataset synthesis --profile"
                + " estimate-profile.json", "", CliOptions.EXIT_CODES})
    public static final class Create extends MemoryCommand.JsonCommand {

        @Mixin
        PlanOptions options = new PlanOptions();

        public Create(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            PlanService.Created created = services.plans().create(options.request(workspace));
            if (json) {
                return "{\"status\":\"" + created.status() + "\",\"planId\":" + created.planId() + ",\"plan\":"
                        + created.plan().reportJson() + "}" + NL;
            }
            return "Plan " + created.planId() + ": " + created.status() + NL
                    + PlanRenderer.text(created.plan().reportJson());
        }
    }

    @Command(name = "show", mixinStandardHelpOptions = true,
            description = "Show a stored plan exactly as created, with the current memory and glossary versions."
                    + " Read only.",
            footer = {"", CliOptions.EXAMPLES, "  repertory plan show --plan 1 --jsonl", "", CliOptions.EXIT_CODES})
    public static final class Show extends MemoryCommand.WorkspaceCommand {

        @Option(names = "--plan", required = true, paramLabel = "<id>", description = "Plan ID.")
        long plan;

        @ArgGroup(exclusive = true, multiplicity = "0..1")
        OutputFormat format;

        public Show(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            PlanQueryService.Shown shown = services.planQueries().show(plan, workspace);
            if (format != null && format.jsonl) {
                return lines(shown.itemJsons());
            }
            if (format != null && format.json) {
                return PLAN_MEMBER + shown.plan().reportJson() + ",\"currentVersions\":"
                        + Json.write(PlanRenderer.currentVersions(shown.currentVersions())).strip() + "}" + NL;
            }
            return "Plan " + shown.plan().planId() + NL + PlanRenderer.text(shown.plan().reportJson())
                    + PlanRenderer.currentVersionsText(shown.currentVersions());
        }
    }

    @Command(name = "list", mixinStandardHelpOptions = true, description = "List stored plans. Read only.",
            footer = {"", CliOptions.EXIT_CODES})
    public static final class ListPlans extends MemoryCommand.JsonCommand {

        public ListPlans(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            List<StoredPlan> plans = services.planQueries().list(workspace);
            if (json) {
                ObjectNode node = Json.object();
                ArrayNode array = node.putArray("plans");
                plans.forEach(p -> array.add(PlanRenderer.summary(p)));
                return Json.write(node);
            }
            StringBuilder text = new StringBuilder("Plans: " + plans.size() + NL);
            for (StoredPlan p : plans) {
                text.append("  ").append(p.planId()).append("  ").append(p.snapshotRef()).append("  ")
                        .append(p.mode()).append(p.memoryOnly() ? " memory-only" : "").append("  items ")
                        .append(p.itemCount()).append("  digest ").append(p.planDigest()).append(NL);
            }
            return text.toString();
        }
    }

    private static String lines(List<String> items) {
        StringBuilder out = new StringBuilder();
        items.forEach(i -> out.append(i).append(NL));
        return out.toString();
    }
}
