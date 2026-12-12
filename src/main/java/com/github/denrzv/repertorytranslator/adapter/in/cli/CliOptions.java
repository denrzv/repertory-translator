package com.github.denrzv.repertorytranslator.adapter.in.cli;

/** Option defaults and descriptions shared by the subcommands. */
final class CliOptions {

    static final String DEFAULT_WORKSPACE = "workspace";
    static final String WORKSPACE_DESCRIPTION = "Workspace directory (default: ./workspace).";
    static final String JSON_DESCRIPTION = "Print exactly one JSON document to stdout.";

    private CliOptions() {
    }
}
