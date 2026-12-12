# Spec Delta

## Purpose

Defines the observable command-line contract of the `repertory` executable that automation and later subcommands rely on. It covers help, version, argument errors, output streams, exit codes and offline startup.

## ADDED Requirements

### Requirement: Help output
The `repertory` command SHALL print English usage help to stdout and exit with code 0 when invoked with `--help` or `-h`. The help SHALL name the command and list the help and version options.

#### Scenario: Long help option
- **GIVEN** no dataset, configuration file or credentials are present
- **WHEN** the user runs `repertory --help`
- **THEN** usage text beginning with `Usage: repertory` is written to stdout
- **AND** nothing is written to stderr
- **AND** the process exits with code 0

#### Scenario: Short help option
- **WHEN** the user runs `repertory -h`
- **THEN** the same usage text as for `--help` is written to stdout
- **AND** the process exits with code 0

### Requirement: Version output
The `repertory` command SHALL print the application name and version to stdout and exit with code 0 when invoked with `--version` or `-V`. The version SHALL match the version of the build artifact.

#### Scenario: Version option
- **WHEN** the user runs `repertory --version`
- **THEN** a single line containing `repertory` and the build version is written to stdout
- **AND** the process exits with code 0

### Requirement: Unknown argument rejection
The `repertory` command SHALL reject unknown options and unexpected positional arguments. It SHALL write a diagnostic that names the offending argument, followed by usage help, to stderr, write nothing to stdout, and exit with usage-error code 2.

#### Scenario: Unknown option
- **WHEN** the user runs `repertory --bogus`
- **THEN** stderr contains a message naming `--bogus` as unknown
- **AND** stdout is empty
- **AND** the process exits with code 2

#### Scenario: Unexpected positional argument
- **WHEN** the user runs `repertory frobnicate`
- **THEN** stderr contains a message naming `frobnicate` as unmatched
- **AND** stdout is empty
- **AND** the process exits with code 2

### Requirement: Missing command handling
When invoked without arguments, the `repertory` command SHALL write usage help to stderr, write nothing to stdout, and exit with usage-error code 2, because no operation was requested.

#### Scenario: No arguments
- **WHEN** the user runs `repertory` with no arguments
- **THEN** usage text is written to stderr
- **AND** stdout is empty
- **AND** the process exits with code 2

### Requirement: Stable exit codes
The CLI SHALL use these documented exit codes: 0 for success, 1 for an unexpected internal failure, and 2 for invalid usage. On an unexpected internal failure, it SHALL write a one-line diagnostic to stderr, without a stack trace unless debug logging is enabled.

#### Scenario: Unexpected internal failure
- **GIVEN** a command whose execution throws an unexpected exception
- **WHEN** that command is executed through the CLI
- **THEN** stderr contains a one-line error message without a stack trace
- **AND** stdout is empty
- **AND** the process exits with code 1

### Requirement: Offline startup
Starting the CLI and processing `--help`, `--version` or invalid arguments SHALL NOT read datasets, configuration files or credential environment variables, open network connections, or create files or directories.

#### Scenario: Help in an empty, offline environment
- **GIVEN** an empty working directory, no credential environment variables and no network access
- **WHEN** the user runs `repertory --help`
- **THEN** the process exits with code 0
- **AND** the working directory remains empty
