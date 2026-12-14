package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.interchange.ExportRequest;
import com.github.denrzv.repertorytranslator.application.interchange.ImportMemoryRequest;
import com.github.denrzv.repertorytranslator.application.memory.BuildRequest;
import com.github.denrzv.repertorytranslator.application.memory.EvidenceDecisionService;
import com.github.denrzv.repertorytranslator.application.memory.EvidencePolicyService;
import com.github.denrzv.repertorytranslator.application.memory.LookupReport;
import com.github.denrzv.repertorytranslator.application.memory.LookupRequest;
import com.github.denrzv.repertorytranslator.application.memory.LookupService;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** {@code repertory memory}: translation memory built from supplied labels (design D8). */
@Command(
        name = "memory",
        mixinStandardHelpOptions = true,
        description = "Build, look up, review and transfer translation memory evidence from supplied labels.",
        subcommands = {MemoryCommand.Build.class, MemoryCommand.Lookup.class, MemoryCommand.Status.class,
            MemoryCommand.Evidence.class, MemoryCommand.Policy.class, MemoryCommand.Export.class,
            MemoryCommand.Import.class},
        footer = {"", CliOptions.EXIT_CODES})
public final class MemoryCommand extends GroupCommand {

    /** Options shared by the commands that read or write a workspace. */
    abstract static class WorkspaceCommand implements Callable<Integer> {

        final CliServices services;

        @Spec
        CommandSpec spec;

        @Option(names = "--workspace", paramLabel = "<dir>", defaultValue = CliOptions.DEFAULT_WORKSPACE,
                description = CliOptions.WORKSPACE_DESCRIPTION)
        Path workspace;

        WorkspaceCommand(CliServices services) {
            this.services = services;
        }

        PrintWriter out() {
            return spec.commandLine().getOut();
        }

        PrintWriter err() {
            return spec.commandLine().getErr();
        }

        @Override
        public final Integer call() {
            out().print(run());
            out().flush();
            return ExitCodes.OK;
        }

        abstract String run();
    }

    /** A workspace command with a single {@code --json} option. */
    abstract static class JsonCommand extends WorkspaceCommand {

        @Option(names = "--json", description = CliOptions.JSON_DESCRIPTION)
        boolean json;

        JsonCommand(CliServices services) {
            super(services);
        }
    }

    @Command(name = "build", mixinStandardHelpOptions = true,
            description = "Record evidence from the supplied labels of one published snapshot.",
            footer = {"", CliOptions.EXAMPLES, "  repertory memory build --dataset synthesis", "",
                CliOptions.EXIT_CODES})
    public static final class Build extends JsonCommand {

        @Option(names = "--dataset", required = true, paramLabel = "<id>",
                description = CliOptions.DATASET_DESCRIPTION)
        String dataset;

        @Option(names = "--snapshot", paramLabel = "<reference>", description = CliOptions.SNAPSHOT_DESCRIPTION)
        String snapshot;

        @Option(names = "--all-scopes", description = CliOptions.ALL_SCOPES_DESCRIPTION)
        boolean allScopes;

        public Build(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            var result = services.build().build(new BuildRequest(dataset, snapshot, allScopes, workspace));
            return json ? MemoryRenderer.json(result) : MemoryRenderer.text(result);
        }
    }

    @Command(name = "lookup", mixinStandardHelpOptions = true,
            description = "Look up reuse decisions for rows of one snapshot. Read only.",
            footer = {"", CliOptions.EXAMPLES, "  repertory memory lookup --dataset synthesis --jsonl",
                "  repertory memory lookup --dataset synthesis --revision 2 --row r10 --json", "",
                MemoryRenderer.LOOKUP_NOTICE, "", CliOptions.EXIT_CODES})
    public static final class Lookup extends WorkspaceCommand {

        @Option(names = "--dataset", required = true, paramLabel = "<id>",
                description = CliOptions.DATASET_DESCRIPTION)
        String dataset;

        @Option(names = "--snapshot", paramLabel = "<reference>", description = CliOptions.SNAPSHOT_DESCRIPTION)
        String snapshot;

        @Option(names = "--revision", paramLabel = "<n>",
                description = "Memory revision to read (default: the latest published).")
        Long revision;

        @Option(names = "--rows", paramLabel = "gaps|all", defaultValue = LookupService.GAPS,
                description = "Rows to look up: gaps (default) or all.")
        String rows;

        @Option(names = "--all-scopes", description = CliOptions.ALL_SCOPES_DESCRIPTION)
        boolean allScopes;

        @Option(names = "--row", paramLabel = "<row key>", description = "Look up this row (repeatable).")
        List<String> rowKeys = new ArrayList<>();

        @ArgGroup(exclusive = true, multiplicity = "0..1")
        OutputFormat format;

        public Lookup(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            if (!LookupService.GAPS.equals(rows) && !"all".equals(rows)) {
                throw new picocli.CommandLine.ParameterException(spec.commandLine(),
                        "Invalid value for option '--rows': expected gaps or all");
            }
            boolean jsonl = format != null && format.jsonl;
            LookupReport report = services.lookup().lookup(new LookupRequest(dataset, snapshot, revision,
                    "all".equals(rows), allScopes, rowKeys, workspace), row -> {
                        if (jsonl) {
                            out().print(MemoryRenderer.jsonLine(row));
                        }
                    });
            if (jsonl) {
                return "";
            }
            return format != null && format.json ? MemoryRenderer.json(report) : MemoryRenderer.text(report);
        }
    }

    @Command(name = "status", mixinStandardHelpOptions = true,
            description = "Report evidence counts at the latest memory revision. Read only.",
            footer = {"", CliOptions.EXIT_CODES})
    public static final class Status extends JsonCommand {

        public Status(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            var report = services.status().status(workspace);
            return json ? MemoryRenderer.json(report) : MemoryRenderer.text(report);
        }
    }

    @Command(name = "evidence", mixinStandardHelpOptions = true,
            description = "Record manual decisions on evidence entries.",
            subcommands = {Reject.class, Flag.class, Clear.class}, footer = {"", CliOptions.EXIT_CODES})
    public static final class Evidence extends GroupCommand {
    }

    /** {@code memory evidence reject|flag|clear}. */
    abstract static class DecisionCommand extends JsonCommand {

        private final DecisionKind kind;

        @Option(names = "--evidence", required = true, paramLabel = "<id>", description = "Evidence ID.")
        String evidence;

        @Option(names = "--reason", required = true, paramLabel = "<text>",
                description = CliOptions.REASON_DESCRIPTION)
        String reason;

        @Option(names = "--preview", description = "List the affected rows without recording anything.")
        boolean preview;

        DecisionCommand(CliServices services, DecisionKind kind) {
            super(services);
            this.kind = kind;
        }

        @Override
        String run() {
            var result = services.decisions().decide(new EvidenceDecisionService.Request(kind, evidence, reason,
                    preview, workspace));
            return json ? MemoryRenderer.json(result) : MemoryRenderer.text(result);
        }
    }

    @Command(name = "reject", mixinStandardHelpOptions = true, description = "Reject an evidence entry.",
            footer = {"", CliOptions.EXAMPLES,
                "  repertory memory evidence reject --evidence <id> --reason \"wrong polarity\" --preview", "",
                CliOptions.EXIT_CODES})
    public static final class Reject extends DecisionCommand {
        public Reject(CliServices services) {
            super(services, DecisionKind.REJECT);
        }
    }

    @Command(name = "flag", mixinStandardHelpOptions = true, description = "Flag an evidence entry for review.",
            footer = {"", CliOptions.EXIT_CODES})
    public static final class Flag extends DecisionCommand {
        public Flag(CliServices services) {
            super(services, DecisionKind.FLAG);
        }
    }

    @Command(name = "clear", mixinStandardHelpOptions = true,
            description = "Withdraw manual decisions; automatic flags remain.", footer = {"", CliOptions.EXIT_CODES})
    public static final class Clear extends DecisionCommand {
        public Clear(CliServices services) {
            super(services, DecisionKind.CLEAR);
        }
    }

    @Command(name = "policy", mixinStandardHelpOptions = true,
            description = "Set and list per-dataset evidence policies that cap reuse by upstream class.",
            subcommands = {PolicySet.class, PolicyList.class}, footer = {"", CliOptions.EXIT_CODES})
    public static final class Policy extends GroupCommand {
    }

    @Command(name = "set", mixinStandardHelpOptions = true,
            description = "Append a policy version; classes not given keep their current caps.",
            footer = {"", CliOptions.EXAMPLES,
                "  repertory memory policy set --dataset synthesis --cap missing=none --reason \"reviewed\"", "",
                CliOptions.EXIT_CODES})
    public static final class PolicySet extends JsonCommand {

        @Option(names = "--dataset", required = true, paramLabel = "<id>",
                description = CliOptions.DATASET_DESCRIPTION)
        String dataset;

        @Option(names = "--cap", required = true, paramLabel = "<class>=<none|suggestion|hint>",
                description = "Cap of an upstream class: path, parent+text (or parent_text), text, unrecognized"
                        + " or missing (repeatable).")
        List<String> caps = new ArrayList<>();

        @Option(names = "--reason", required = true, paramLabel = "<text>",
                description = CliOptions.REASON_DESCRIPTION)
        String reason;

        public PolicySet(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            var version = services.policies().set(new EvidencePolicyService.SetRequest(dataset, caps, reason,
                    workspace));
            return json ? MemoryRenderer.json(version) : MemoryRenderer.text(version);
        }
    }

    @Command(name = "list", mixinStandardHelpOptions = true, description = "List every policy version. Read only.",
            footer = {"", CliOptions.EXIT_CODES})
    public static final class PolicyList extends JsonCommand {

        public PolicyList(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            var versions = services.policies().list(workspace);
            return json ? MemoryRenderer.json(versions) : MemoryRenderer.text(versions);
        }
    }

    @Command(name = "export", mixinStandardHelpOptions = true,
            description = "Export memory as a bundle file. Never replaces an existing file.",
            footer = {"", CliOptions.EXAMPLES, "  repertory memory export --output ../memory.jsonl",
                "  repertory memory export --output ../a.jsonl --source-dataset a --narrow-scope dataset:b", "",
                MemoryRenderer.EXPORT_NOTICE, "", CliOptions.EXIT_CODES})
    public static final class Export extends JsonCommand {

        @Option(names = "--output", required = true, paramLabel = "<file>",
                description = "New bundle file outside the workspace.")
        Path output;

        @Option(names = "--source-dataset", paramLabel = "<id>",
                description = "Export only evidence of this dataset (repeatable).")
        List<String> sourceDatasets = new ArrayList<>();

        @Option(names = "--narrow-scope", paramLabel = "dataset:<id>",
                description = "Restrict exported scopes to one dataset; others are omitted.")
        String narrowScope;

        public Export(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            var result = services.export().export(new ExportRequest(output, sourceDatasets, narrowScope,
                    workspace));
            return json ? MemoryRenderer.json(result) : MemoryRenderer.text(result);
        }
    }

    @Command(name = "import", mixinStandardHelpOptions = true,
            description = "Import a memory bundle; creates a missing workspace. Scopes are kept or narrowed.",
            footer = {"", CliOptions.EXAMPLES, "  repertory memory import --input ../memory.jsonl", "",
                MemoryRenderer.IMPORT_NOTICE, "", CliOptions.EXIT_CODES})
    public static final class Import extends JsonCommand {

        @Option(names = "--input", required = true, paramLabel = "<file>", description = "Bundle file.")
        Path input;

        @Option(names = "--narrow-scope", paramLabel = "dataset:<id>",
                description = "Restrict imported scopes to one dataset; others are omitted.")
        String narrowScope;

        public Import(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            var result = services.importer().importBundle(new ImportMemoryRequest(input, narrowScope, workspace));
            return json ? MemoryRenderer.json(result) : MemoryRenderer.text(result);
        }
    }
}
