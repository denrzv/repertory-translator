package com.github.denrzv.repertorytranslator.adapter.in.cli;

import java.util.concurrent.Callable;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** A command group: invoked without a subcommand it is a usage error, so it exits with code 2. */
abstract class GroupCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Override
    public Integer call() {
        throw new ParameterException(spec.commandLine(), "Missing subcommand of " + spec.qualifiedName() + ".");
    }
}
