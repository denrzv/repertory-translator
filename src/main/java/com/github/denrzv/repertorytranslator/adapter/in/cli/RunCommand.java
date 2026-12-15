package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.execution.ReconcileService;
import com.github.denrzv.repertorytranslator.application.execution.ResumeService;
import com.github.denrzv.repertorytranslator.application.execution.RunExportService;
import com.github.denrzv.repertorytranslator.application.execution.RunOrchestrator;
import com.github.denrzv.repertorytranslator.application.execution.RunQualityService;
import com.github.denrzv.repertorytranslator.application.execution.RunStatusService;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.planning.StoredPlan;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import tools.jackson.databind.JsonNode;

/**
 * {@code repertory run}: the minimal M5 Lite sequential pipeline. Start, resume and reconcile own the workspace
 * lock; status, export and quality read only. DeepL is the sole real MVP provider; mock is the offline provider
 * and the delivered OpenAI adapter is dormant.
 */
@Command(
        name = "run",
        mixinStandardHelpOptions = true,
        description = "Start, resume, inspect, reconcile, report quality and export a sequential translation run.",
        subcommands = {RunCommand.Start.class, RunCommand.Resume.class, RunCommand.Status.class,
            RunCommand.Reconcile.class, RunCommand.Export.class, RunCommand.Quality.class},
        footer = {"", CliOptions.EXIT_CODES})
public final class RunCommand extends GroupCommand {

    private static final String OPT_IN_DESCRIPTION = "Explicit opt-in operations; M5 Lite accepts only translate.";

    private RunCommand() {
    }

    @Command(name = "start", mixinStandardHelpOptions = true,
            description = "Start a run and execute its first sequential pass. Paid execution requires --budget and"
                    + " --opt-in.",
            footer = {"", CliOptions.EXAMPLES,
                "  repertory run start --plan 1 --provider mock",
                "  repertory run start --plan 1 --provider deepl --settings provider-settings.json"
                        + " --budget EUR:1.00 --opt-in translate",
                "", CliOptions.EXIT_CODES})
    public static final class Start extends MemoryCommand.JsonCommand {

        @Option(names = "--plan", required = true, paramLabel = "<id>", description = "Published plan ID.")
        long plan;

        @Option(names = "--provider", required = true, paramLabel = "mock|deepl", description = "Provider.")
        String provider;

        @Option(names = "--settings", paramLabel = "<file>", description = "Local provider settings file; required"
                + " for deepl.")
        Path settings;

        @Option(names = "--budget", paramLabel = "<CURRENCY>:<amount>", description = "Budget reserved before paid"
                + " execution; required for deepl.")
        String budget;

        @Option(names = "--opt-in", paramLabel = "<operations>", description = OPT_IN_DESCRIPTION)
        String optIn;

        public Start(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            ProviderName name = parseProvider(provider);
            StoredPlan stored = services.planQueries().plan(plan, workspace);
            ProviderSettingsFile file = settings == null ? null : services.providerSettings().read(settings);
            Set<Operation> operations = parseOptIn(optIn);
            OptIn consent = operations == null ? null
                    : new OptIn(name, stored.planId(), stored.planDigest(), operations);
            if (name != ProviderName.MOCK && dispatchable(stored)) {
                requirePaidStart(budget, consent);
            }
            RunOrchestrator.StartRequest request = new RunOrchestrator.StartRequest(stored.planId(),
                    stored.planDigest(), name, file, 1, 1, budget, workspace);
            ResumeService.StartedRun result = services.runService().startAndExecute(request, consent,
                    id -> emitRunId(err(), id));
            return json ? RunRenderer.startJson(result, name) : RunRenderer.startText(result, name);
        }
    }

    @Command(name = "resume", mixinStandardHelpOptions = true,
            description = "Resume a run sequentially; external execution requires a fresh --opt-in.",
            footer = {"", CliOptions.EXAMPLES,
                "  repertory run resume --run 1",
                "  repertory run resume --run 1 --opt-in translate", "", CliOptions.EXIT_CODES})
    public static final class Resume extends MemoryCommand.JsonCommand {

        @Option(names = "--run", required = true, paramLabel = "<id>", description = "Run ID.")
        long run;

        @Option(names = "--opt-in", paramLabel = "<operations>", description = OPT_IN_DESCRIPTION)
        String optIn;

        public Resume(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            Set<Operation> operations = parseOptIn(optIn);
            RunStatusService.Status status = services.runStatus().status(run, workspace);
            OptIn consent = operations == null ? null
                    : new OptIn(status.provider(), status.planId(), status.planDigest(), operations);
            RunOrchestrator.ExecutionReport report = services.runService().resume(workspace, run, consent);
            return json ? RunRenderer.resumeJson(report) : RunRenderer.resumeText(report);
        }
    }

    @Command(name = "status", mixinStandardHelpOptions = true,
            description = "Show run state, coverage counts, failures, balances and unresolved charges. Read only.",
            footer = {"", CliOptions.EXIT_CODES})
    public static final class Status extends MemoryCommand.JsonCommand {

        @Option(names = "--run", required = true, paramLabel = "<id>", description = "Run ID.")
        long run;

        public Status(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            RunStatusService.Status status = services.runStatus().status(run, workspace);
            return json ? RunRenderer.statusJson(status) : RunRenderer.statusText(status);
        }
    }

    @Command(name = "reconcile", mixinStandardHelpOptions = true,
            description = "Settle or release an unresolved charge atomically without creating a translation result.",
            footer = {"", CliOptions.EXAMPLES,
                "  repertory run reconcile --run 1 --attempt 1 --decision release --reason \"not billed\"",
                "  repertory run reconcile --run 1 --attempt 1:1:TRANSLATE --decision settle"
                        + " --amount EUR:0.005000 --reason invoice", "", CliOptions.EXIT_CODES})
    public static final class Reconcile extends MemoryCommand.JsonCommand {

        @Option(names = "--run", required = true, paramLabel = "<id>", description = "Run ID.")
        long run;

        @Option(names = "--attempt", required = true, paramLabel = "<id>", description = "Attempt ID: position,"
                + " position:sequence[:OPERATION], or runId:position:sequence:OPERATION.")
        String attempt;

        @Option(names = "--decision", required = true, paramLabel = "settle|release",
                description = "Owner financial decision.")
        String decision;

        @Option(names = "--amount", paramLabel = "<CURRENCY>:<amount>",
                description = "Settlement amount; required for settle.")
        String amount;

        @Option(names = "--reason", paramLabel = "<text>", description = "Non-empty reason for the decision.")
        String reason;

        public Reconcile(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            ReconcileService.Decision decisionValue = parseDecision(decision);
            AttemptRef ref = parseAttempt(attempt, run);
            if (decisionValue == ReconcileService.Decision.SETTLE && (amount == null || amount.isBlank())) {
                throw new InvalidRequest("a settlement decision requires an amount");
            }
            if (reason == null || reason.isBlank()) {
                throw new InvalidRequest(ReconcileService.REASON_REQUIRED);
            }
            ReconcileService.Result result = services.runService().reconcile(workspace, run,
                    new ReconcileService.Request(ref, decisionValue, amount, reason));
            return json ? RunRenderer.reconcileJson(run, result) : RunRenderer.reconcileText(result);
        }
    }

    @Command(name = "export", mixinStandardHelpOptions = true,
            description = "Export successful translation results as deterministic JSONL without overwriting a file.",
            footer = {"", CliOptions.EXAMPLES,
                "  repertory run export --run 1 --output results.jsonl --json", "",
                RunExportService.NOTICE, "", CliOptions.EXIT_CODES})
    public static final class Export extends MemoryCommand.JsonCommand {

        @Option(names = "--run", required = true, paramLabel = "<id>", description = "Run ID.")
        long run;

        @Option(names = "--output", required = true, paramLabel = "<file>",
                description = "New JSONL file outside the workspace.")
        Path output;

        public Export(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            RunExportService.ExportResult result = services.runExport().export(workspace, run, output);
            return json ? RunRenderer.exportJson(result) : RunRenderer.exportText(result);
        }
    }

    @Command(name = "quality", mixinStandardHelpOptions = true,
            description = "Report advisory quality flags for successful results of a run. Read only; no network.",
            footer = {"", CliOptions.EXAMPLES,
                "  repertory run quality --run 1",
                "  repertory run quality --run 1 --limit 0 --json", "",
                RunQualityService.NOTICE, "", CliOptions.EXIT_CODES})
    public static final class Quality extends MemoryCommand.JsonCommand {

        @Option(names = "--run", required = true, paramLabel = "<id>", description = "Run ID.")
        long run;

        @Option(names = "--limit", paramLabel = "<n>", defaultValue = "20",
                description = "Maximum flagged samples to list (0-20; 0 disables the sample).")
        int limit;

        public Quality(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            RunQualityService.Report report = services.runQuality().report(workspace, run, limit);
            return json ? RunRenderer.qualityJson(report) : RunRenderer.qualityText(report);
        }
    }

    private static void emitRunId(PrintWriter err, long runId) {
        err.println("repertory: run " + runId + " executing");
        err.flush();
    }

    private static ProviderName parseProvider(String text) {
        ProviderName provider;
        try {
            provider = ProviderName.parse(text);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest(e.getMessage(), e);
        }
        if (provider == ProviderName.OPENAI) {
            throw new InvalidRequest("openai is dormant in M5 Lite; use deepl or mock");
        }
        return provider;
    }

    private static void requirePaidStart(String budget, OptIn consent) {
        if (budget == null || budget.isBlank()) {
            throw new InvalidRequest("run start requires --budget <CUR>:<amount> for paid execution");
        }
        if (consent == null) {
            throw new InvalidRequest("run start requires --opt-in for external translation work");
        }
    }

    private static boolean dispatchable(StoredPlan plan) {
        try {
            JsonNode report = Json.MAPPER.readTree(plan.reportJson());
            JsonNode eligibility = report.get("eligibility");
            JsonNode dispatchable = eligibility == null ? null : eligibility.get("dispatchable");
            return dispatchable != null && dispatchable.booleanValue();
        } catch (RuntimeException e) {
            return true;
        }
    }

    private static Set<Operation> parseOptIn(String text) {
        if (text == null) {
            return null;
        }
        Set<Operation> operations = new LinkedHashSet<>();
        for (String part : text.split(",", -1)) {
            String name = part.strip().toUpperCase(Locale.ROOT).replace('-', '_');
            if (name.isEmpty()) {
                throw new InvalidRequest("--opt-in requires at least one operation");
            }
            Operation operation;
            try {
                operation = Operation.valueOf(name);
            } catch (IllegalArgumentException e) {
                throw new InvalidRequest("unknown --opt-in operation: " + part.strip());
            }
            if (operation != Operation.TRANSLATE) {
                throw new InvalidRequest("external glossary operations are disabled in M5 Lite; --opt-in accepts"
                        + " only TRANSLATE");
            }
            operations.add(operation);
        }
        return Set.copyOf(operations);
    }

    private static ReconcileService.Decision parseDecision(String text) {
        try {
            return ReconcileService.Decision.valueOf(text.strip().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw new InvalidRequest("invalid --decision: expected settle or release");
        }
    }

    private static AttemptRef parseAttempt(String text, long runId) {
        String[] parts = text.strip().split(":", -1);
        try {
            long ownerRun = runId;
            int offset = 0;
            if (parts.length == 4) {
                ownerRun = Long.parseLong(parts[0]);
                if (ownerRun != runId) {
                    throw new InvalidRequest("attempt does not belong to run " + runId);
                }
                offset = 1;
            }
            int position = Integer.parseInt(parts[offset]);
            int sequence = parts.length > offset + 1 ? Integer.parseInt(parts[offset + 1]) : 1;
            Operation operation = parts.length > offset + 2
                    ? Operation.valueOf(parts[offset + 2].strip().toUpperCase(Locale.ROOT)) : Operation.TRANSLATE;
            if (parts.length < 1 || parts.length > 4 || (parts.length == 4 && offset != 1)) {
                throw new InvalidRequest("invalid --attempt ID: expected position[:sequence[:OPERATION]] or"
                        + " runId:position:sequence:OPERATION");
            }
            return new AttemptRef(ownerRun, position, sequence, operation);
        } catch (InvalidRequest e) {
            throw e;
        } catch (RuntimeException e) {
            throw new InvalidRequest("invalid --attempt ID: expected position[:sequence[:OPERATION]] or"
                    + " runId:position:sequence:OPERATION");
        }
    }
}
