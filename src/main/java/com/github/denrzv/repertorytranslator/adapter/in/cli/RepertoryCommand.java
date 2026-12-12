package com.github.denrzv.repertorytranslator.adapter.in.cli;

import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * Root {@code repertory} command. In M0 it only offers help and version; operations are added as
 * subcommands in later milestones.
 */
@Command(
        name = "repertory",
        mixinStandardHelpOptions = true,
        versionProvider = VersionProvider.class,
        description = "Local-first CLI for Russian localization of historical repertory rubric labels.",
        footer = {"", "Exit codes: 0 success, 1 internal error, 2 invalid usage."})
public final class RepertoryCommand implements Callable<Integer> {

    /** Message used when no operation was requested. */
    public static final String MISSING_COMMAND = "Missing command: no operation was requested.";

    @Spec
    private CommandSpec spec;

    @Override
    public Integer call() {
        // No subcommands exist yet, so any invocation without --help/--version is a usage error.
        throw new ParameterException(spec.commandLine(), MISSING_COMMAND);
    }
}
