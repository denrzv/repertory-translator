package com.github.denrzv.repertorytranslator.adapter.in.cli;

import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * Root {@code repertory} command. It offers help and version, and runs operations through its subcommands.
 */
@Command(
        name = "repertory",
        mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class,
        description = "Local-first CLI for Russian localization of historical repertory rubric labels.",
        subcommands = {ImportCommand.class, CoverageCommand.class, MemoryCommand.class, GlossaryCommand.class,
            PlanCommand.class, ProviderCommand.class, RunCommand.class},
        footer = {"", "Exit codes: 0 success, 1 internal error, 2 invalid usage, 3 rejected input or workspace."})
public final class RepertoryCommand implements Callable<Integer> {

    /** Message used when no operation was requested. */
    public static final String MISSING_COMMAND = "Missing command: no operation was requested.";

    @Spec
    private CommandSpec spec;

    @Override
    public Integer call() {
        // Without a subcommand, any invocation other than --help or --version is a usage error.
        throw new ParameterException(spec.commandLine(), MISSING_COMMAND);
    }
}
