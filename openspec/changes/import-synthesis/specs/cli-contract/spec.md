# Spec Delta

## MODIFIED Requirements

### Requirement: Stable exit codes
The CLI SHALL use these documented exit codes:
- 0 for success
- 1 for an unexpected internal failure
- 2 for invalid usage
- 3 for rejected input or workspace data, including a workspace locked by another process

On an unexpected internal failure, it SHALL write a single generic diagnostic line to stderr that names the failure type but not the exception message or stack trace.

#### Scenario: Unexpected internal failure
- **GIVEN** a command whose execution throws an unexpected exception
- **WHEN** that command is executed through the CLI
- **THEN** stderr contains exactly one diagnostic line, which names the exception type
- **AND** stderr does not contain the exception message or a stack trace
- **AND** stdout is empty
- **AND** the process exits with code 1

#### Scenario: Rejected input
- **GIVEN** an input file that fails a hard validation check
- **WHEN** the user runs `repertory import` with it
- **THEN** stderr explains why the input was rejected
- **AND** stdout is empty
- **AND** the process exits with code 3

### Requirement: Offline startup
Starting the CLI and processing `--help`, `--version`, subcommand help or invalid arguments SHALL NOT read datasets, configuration files or credential environment variables, open network connections, or create files or directories.

#### Scenario: Help in an empty environment without credentials
- **GIVEN** an empty working directory and no credential environment variables
- **WHEN** the user runs `repertory --help`
- **THEN** the process exits with code 0
- **AND** the working directory remains empty

#### Scenario: Help without network connectivity
- **GIVEN** an environment with no network connectivity other than loopback
- **WHEN** the user runs `repertory --help` and `repertory --bogus`
- **THEN** they exit with codes 0 and 2 respectively, without network-related errors

#### Scenario: Subcommand help creates nothing
- **GIVEN** an empty working directory
- **WHEN** the user runs `repertory import --help` and `repertory coverage --help`
- **THEN** each prints usage to stdout and exits with code 0
- **AND** the working directory remains empty

## ADDED Requirements

### Requirement: Subcommands
The root help SHALL list the `import` and `coverage` subcommands. Each subcommand SHALL support `--help`, reject unknown options with exit code 2, and never prompt for input.

#### Scenario: Root help lists subcommands
- **WHEN** the user runs `repertory --help`
- **THEN** stdout lists `import` and `coverage`

#### Scenario: Unknown subcommand option
- **WHEN** the user runs `repertory coverage --bogus`
- **THEN** stderr names `--bogus` as unknown
- **AND** stdout is empty
- **AND** the process exits with code 2

### Requirement: Import command
`repertory import` SHALL require `--adapter` (`synthesis` or `jsonl`), `--dataset` and `--input`. It SHALL accept `--workspace`, `--edition`, `--license-evidence`, a repeatable `--rights` and `--json`. On success it SHALL print a summary to stdout and exit 0. The summary covers the snapshot reference, whether the snapshot was newly imported or already registered, the row and reference counts, the anomaly counts by type, the quarantined row and link counts, and the rights.

#### Scenario: Successful import summary in JSON
- **WHEN** the user runs `repertory import --adapter jsonl --dataset synthetic-tree --input examples/rubrics.jsonl --workspace ws --json`
- **THEN** stdout contains exactly one JSON document with `status` `IMPORTED`, the snapshot reference, `rows` 3 and an `anomalies` object
- **AND** stderr is empty
- **AND** the process exits with code 0

#### Scenario: Missing input file
- **WHEN** the user runs `repertory import --adapter jsonl --dataset demo --input does-not-exist.jsonl`
- **THEN** stderr states that the input file does not exist
- **AND** the process exits with code 2

### Requirement: Coverage command
`repertory coverage` SHALL require `--dataset`, and SHALL accept `--snapshot`, `--workspace` and `--json`. It SHALL print the coverage report defined by the `coverage-reporting` capability to stdout. It SHALL NOT modify the workspace.

#### Scenario: Coverage leaves the workspace unchanged
- **GIVEN** a workspace with one imported snapshot
- **WHEN** the user runs `repertory coverage --dataset <id> --workspace <dir>`
- **THEN** the report is printed to stdout and the process exits with code 0
- **AND** the workspace database is byte-for-byte unchanged
