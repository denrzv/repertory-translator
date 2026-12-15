package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.ImportSnapshotService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** {@code repertory import}: registers one input file as an immutable snapshot of a dataset. */
@Command(
        name = "import",
        mixinStandardHelpOptions = true,
        description = "Import a source file as an immutable snapshot of a dataset. The input is never modified.",
        footer = {"", "Examples:",
            "  repertory import --adapter jsonl --dataset synthetic-tree --input examples/rubrics.jsonl",
            "  repertory import --adapter synthesis --dataset synthesis --input synthesis.sqlite --json",
            "  repertory import --adapter oorep --dataset publicum --input repertory.sqlite --json",
            "", "Exit codes: 0 success, 1 internal error, 2 invalid usage, 3 rejected input or workspace."})
public final class ImportCommand implements Callable<Integer> {

    private final Supplier<ImportSnapshotService> service;

    @Spec
    private CommandSpec spec;

    @Option(names = "--adapter", required = true, paramLabel = "<adapter>",
            description = "Source adapter: synthesis, jsonl or oorep.")
    private String adapter;

    @Option(names = "--dataset", required = true, paramLabel = "<id>",
            description = "Dataset ID, matching [a-z0-9][a-z0-9-]{0,62}.")
    private String dataset;

    @Option(names = "--input", required = true, paramLabel = "<file>", description = "Input file, read only.")
    private Path input;

    @Option(names = "--workspace", paramLabel = "<dir>", defaultValue = CliOptions.DEFAULT_WORKSPACE,
            description = CliOptions.WORKSPACE_DESCRIPTION)
    private Path workspace;

    @Option(names = "--edition", paramLabel = "<text>", description = "Source edition; \"unknown\" if omitted.")
    private String edition;

    @Option(names = "--license-evidence", paramLabel = "<text>",
            description = "Where the license terms are recorded; \"unknown\" if omitted.")
    private String licenseEvidence;

    @Option(names = "--rights", paramLabel = "<decision>=<value>",
            description = "Rights decision, repeatable: external-processing, cross-dataset-reuse or redistribution"
                    + " = permitted, denied or unknown. Each defaults to unknown, which is not permitted.")
    private List<String> rights = new ArrayList<>();

    @Option(names = "--json", description = CliOptions.JSON_DESCRIPTION)
    private boolean json;

    public ImportCommand(Supplier<ImportSnapshotService> service) {
        this.service = service;
    }

    @Override
    public Integer call() {
        ImportResult result = service.get().importSnapshot(
                new ImportRequest(adapter, dataset, input, workspace, edition, licenseEvidence, rights));
        spec.commandLine().getOut().print(json ? ImportRenderer.json(result) : ImportRenderer.text(result));
        return ExitCodes.OK;
    }
}
