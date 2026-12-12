package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.coverage.CoverageReport;
import com.github.denrzv.repertorytranslator.application.coverage.CoverageRequest;
import com.github.denrzv.repertorytranslator.application.coverage.CoverageService;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** {@code repertory coverage}: reports supplied-label and full-path coverage of one snapshot, read only. */
@Command(
        name = "coverage",
        mixinStandardHelpOptions = true,
        description = "Report supplied Russian label and full-path coverage of one published snapshot."
                + " The workspace is not modified.",
        footer = {"", "Examples:",
            "  repertory coverage --dataset synthetic-tree",
            "  repertory coverage --dataset synthesis --snapshot <reference> --json",
            "", "Exit codes: 0 success, 1 internal error, 2 invalid usage, 3 rejected input or workspace."})
public final class CoverageCommand implements Callable<Integer> {

    private final Supplier<CoverageService> service;

    @Spec
    private CommandSpec spec;

    @Option(names = "--dataset", required = true, paramLabel = "<id>", description = "Dataset ID.")
    private String dataset;

    @Option(names = "--snapshot", paramLabel = "<reference>",
            description = "Full snapshot reference; required when the dataset has several snapshots.")
    private String snapshot;

    @Option(names = "--workspace", paramLabel = "<dir>", defaultValue = CliOptions.DEFAULT_WORKSPACE,
            description = CliOptions.WORKSPACE_DESCRIPTION)
    private Path workspace;

    @Option(names = "--json", description = CliOptions.JSON_DESCRIPTION)
    private boolean json;

    public CoverageCommand(Supplier<CoverageService> service) {
        this.service = service;
    }

    @Override
    public Integer call() {
        CoverageReport report = service.get().report(new CoverageRequest(dataset, snapshot, workspace));
        spec.commandLine().getOut().print(json ? CoverageRenderer.json(report) : CoverageRenderer.text(report));
        return ExitCodes.OK;
    }
}
