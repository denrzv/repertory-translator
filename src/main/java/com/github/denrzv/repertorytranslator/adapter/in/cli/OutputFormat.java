package com.github.denrzv.repertorytranslator.adapter.in.cli;

import picocli.CommandLine.Option;

/** The mutually exclusive {@code --json} and {@code --jsonl} options; both together exit with code 2. */
final class OutputFormat {

    @Option(names = "--json", required = true, description = CliOptions.JSON_DESCRIPTION)
    boolean json;

    @Option(names = "--jsonl", required = true, description = "Print one JSON object per line to stdout.")
    boolean jsonl;
}
