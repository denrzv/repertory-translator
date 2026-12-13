package com.github.denrzv.repertorytranslator.adapter.in.cli;

/** Option defaults and descriptions shared by the subcommands. */
final class CliOptions {

    static final String DEFAULT_WORKSPACE = "workspace";
    static final String WORKSPACE_DESCRIPTION = "Workspace directory (default: ./workspace).";
    static final String JSON_DESCRIPTION = "Print exactly one JSON document to stdout.";

    static final String DATASET_DESCRIPTION = "Dataset ID.";
    static final String SNAPSHOT_DESCRIPTION = "Full snapshot reference; required when the dataset has several"
            + " snapshots.";
    static final String ALL_SCOPES_DESCRIPTION = "Include chapters outside the default working scope.";
    static final String REASON_DESCRIPTION = "Reason recorded with the change.";
    static final String EXIT_CODES = "Exit codes: 0 success, 1 internal error, 2 invalid usage, 3 rejected input or"
            + " workspace.";
    static final String EXAMPLES = "Examples:";

    private CliOptions() {
    }
}
