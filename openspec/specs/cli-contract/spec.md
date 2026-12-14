# cli-contract Specification

## Purpose

Defines the observable command-line contract of the `repertory` executable that automation and later subcommands rely on. It covers help, version, argument errors, output streams, exit codes and offline startup.

## Requirements

### Requirement: Help output
The `repertory` command SHALL print English usage help to stdout, write nothing to stderr, and exit with code 0 when invoked with `--help` or `-h`. The help SHALL name the command and list the help and version options.

#### Scenario: Long help option
- **GIVEN** no dataset, configuration file or credentials are present
- **WHEN** the user runs `repertory --help`
- **THEN** usage text beginning with `Usage: repertory` is written to stdout
- **AND** stderr is empty
- **AND** the process exits with code 0

#### Scenario: Short help option
- **WHEN** the user runs `repertory -h`
- **THEN** the same usage text as for `--help` is written to stdout
- **AND** stderr is empty
- **AND** the process exits with code 0

### Requirement: Version output
The `repertory` command SHALL print the application name and version to stdout, write nothing to stderr, and exit with code 0 when invoked with `--version` or `-V`. The version SHALL match the version of the build artifact.

#### Scenario: Long version option
- **WHEN** the user runs `repertory --version`
- **THEN** a single line containing `repertory` and the build version is written to stdout
- **AND** stderr is empty
- **AND** the process exits with code 0

#### Scenario: Short version option
- **WHEN** the user runs `repertory -V`
- **THEN** the same line as for `--version` is written to stdout
- **AND** stderr is empty
- **AND** the process exits with code 0

### Requirement: Unknown argument rejection
The `repertory` command SHALL reject unknown options and unexpected positional arguments. It SHALL write a diagnostic that identifies the offending argument, followed by usage help, to stderr, write nothing to stdout, and exit with usage-error code 2. Echoed arguments are subject to the credential protection defined by the `diagnostic-logging` capability.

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

### Requirement: Subcommands
The root help SHALL list the `import`, `coverage`, `memory`, `glossary`, `plan` and `provider` subcommands. Each subcommand SHALL support `--help`, reject unknown options with exit code 2, and never prompt for input. A group invoked without a subcommand SHALL print its usage to stderr and exit with code 2.

#### Scenario: Root help lists subcommands
- **WHEN** the user runs `repertory --help`
- **THEN** stdout lists `import`, `coverage`, `memory`, `glossary`, `plan` and `provider`

#### Scenario: Unknown subcommand option
- **WHEN** the user runs `repertory coverage --bogus`
- **THEN** stderr names `--bogus` as unknown
- **AND** stdout is empty
- **AND** the process exits with code 2

#### Scenario: Nested subcommand help creates nothing
- **GIVEN** an empty working directory
- **WHEN** the user runs `repertory memory --help`, `repertory memory evidence reject --help`, `repertory glossary candidates --help`, `repertory plan preview --help` and `repertory provider preview --help`
- **THEN** each prints usage to stdout and exits with code 0
- **AND** the working directory remains empty

#### Scenario: Group without a subcommand
- **WHEN** the user runs `repertory memory`
- **THEN** usage for `memory` is written to stderr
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

### Requirement: Memory and glossary command groups
`repertory memory` SHALL group `build`, `lookup`, `status`, `evidence` (with `reject`, `flag` and `clear`), `policy` (with `set` and `list`), `export` and `import`. `repertory glossary` SHALL group `candidates`, `approve`, `retire` and `list`.

#### Scenario: Group help lists its subcommands
- **WHEN** the user runs `repertory memory --help`
- **THEN** stdout lists `build`, `lookup`, `status`, `evidence`, `policy`, `export` and `import`
- **AND** the process exits with code 0

### Requirement: Memory and glossary output
Every `memory` and `glossary` subcommand SHALL print a human-readable result to stdout by default. With `--json` stdout SHALL contain exactly one JSON document; with `--jsonl`, where offered, one JSON object per line. Diagnostics SHALL go to stderr. Passing both `--json` and `--jsonl` SHALL exit with code 2. JSON field names SHALL be stable.

#### Scenario: JSON status output
- **GIVEN** a workspace with built memory
- **WHEN** the user runs `repertory memory status --json`
- **THEN** stdout parses as exactly one JSON document
- **AND** stderr is empty

### Requirement: Plan command group
`repertory plan` SHALL group `preview`, `create`, `show` and `list`. Only `create` SHALL write to the workspace. No `plan` subcommand SHALL open a network connection or read credential environment variables.

#### Scenario: Plan group help
- **WHEN** the user runs `repertory plan --help`
- **THEN** stdout lists `preview`, `create`, `show` and `list`
- **AND** the process exits with code 0

#### Scenario: Plan group without a subcommand
- **WHEN** the user runs `repertory plan`
- **THEN** usage for `plan` is written to stderr
- **AND** stdout is empty
- **AND** the process exits with code 2

#### Scenario: Planning in a network-isolated environment
- **GIVEN** an environment with no network connectivity other than loopback and no credential environment variables
- **WHEN** the user runs `repertory plan preview` and `repertory plan create` with a fixture workspace and a profile
- **THEN** both exit with code 0 without network-related errors

### Requirement: Plan output
Every `plan` subcommand SHALL print a human-readable result to stdout by default. With `--json`, stdout SHALL contain exactly one JSON document. `preview` and `show` SHALL also offer `--jsonl`, which prints one JSON object per item. Passing both `--json` and `--jsonl` SHALL exit with code 2. Diagnostics SHALL go to stderr. JSON field names SHALL be stable, and amounts SHALL be decimal strings.

#### Scenario: JSON preview output
- **GIVEN** a fixture workspace with built memory
- **WHEN** the user runs `repertory plan preview --dataset synthesis-fixture --json`
- **THEN** stdout parses as exactly one JSON document
- **AND** stderr is empty

#### Scenario: Conflicting output options
- **WHEN** the user runs `repertory plan preview --dataset synthesis-fixture --json --jsonl`
- **THEN** the process exits with code 2

### Requirement: Provider command group
`repertory provider` SHALL group `list` and `preview`. No `provider` subcommand SHALL write to the workspace, open a network connection or read a credential environment variable. `provider list` SHALL show each provider's name, adapter contract version, contract verification date and, with `--settings <file>`, its settings fingerprint.

#### Scenario: Provider group help
- **WHEN** the user runs `repertory provider --help`
- **THEN** stdout lists `list` and `preview`
- **AND** the process exits with code 0

#### Scenario: Providers listed offline
- **GIVEN** an environment with no network connectivity other than loopback and no credential environment variables
- **WHEN** the user runs `repertory provider list --settings examples/provider-settings.example.json`
- **THEN** stdout lists `mock`, `deepl` and `openai` with their contract versions, verification dates and settings fingerprints
- **AND** the process exits with code 0

### Requirement: Provider preview
`repertory provider preview --plan <id> --provider <name>` SHALL report how the stored plan's provider items would be split into requests for that provider under its settings, without sending anything. Payload text SHALL be shown only with `--show-payload`.

#### Scenario: Preview of an unpermitted plan
- **GIVEN** a stored plan for a snapshot whose external-processing right is `UNKNOWN`
- **WHEN** the user runs `repertory provider preview --plan 1 --provider deepl --json`
- **THEN** the report shows 0 eligible requests and every provider item with reason `EXTERNAL_PROCESSING_NOT_PERMITTED`
- **AND** the report states the recorded right `UNKNOWN` unchanged
- **AND** it does not present the plan's hypothetical M3 request estimate as a dispatchable request count
- **AND** the process exits with code 0

#### Scenario: Payload hidden by default
- **GIVEN** a stored plan for a synthetic snapshot that permits external processing
- **WHEN** the user runs `repertory provider preview --plan 1 --provider openai`
- **THEN** stdout reports request counts and sizes but no source text, context, glossary term or hint

#### Scenario: Unknown plan or provider
- **WHEN** the user runs `repertory provider preview --plan 99 --provider deepl` for a missing plan, or `--provider other`
- **THEN** stderr names the problem
- **AND** the process exits with code 2

### Requirement: Provider preview contents
A provider preview SHALL report the snapshot's recorded external-processing right, the settings fingerprint, the eligible request count, the items, texts and bytes of each request, the items not sent with their reasons, and the capability gaps `HINTS_NOT_SUPPORTED` and `GLOSSARY_NOT_APPLIED` with the hints omitted and entries not applied.

#### Scenario: DeepL preview of siblings with hints
- **GIVEN** a stored plan for a synthetic permitted snapshot with 3 sibling provider items, one of them with 1 transmitted hint
- **WHEN** the user runs `repertory provider preview --plan 1 --provider deepl --json`
- **THEN** the report shows 1 request with 3 texts
- **AND** one item with `HINTS_NOT_SUPPORTED` and 1 hint not sent

### Requirement: Provider preview costs
A provider preview SHALL report each request's conservative reservation estimate with its assumptions when the plan's price role matches the provider, and `PRICE_PROFILE_MISMATCH` with the mismatching field otherwise. It SHALL list the DeepL glossaries a run would need with status `UNRESOLVED` and no glossary ID, and SHALL NOT perform any glossary lookup or creation.

#### Scenario: Price role for another provider
- **GIVEN** a stored permitted synthetic plan priced with the example profile, whose translation role names provider `example-mt`
- **WHEN** the user runs `repertory provider preview --plan 1 --provider deepl --json`
- **THEN** each request reports `PRICE_PROFILE_MISMATCH` naming the provider instead of a cost
- **AND** the process exits with code 0

### Requirement: Provider output
Each `provider` subcommand SHALL print a human-readable result to stdout by default, and exactly one JSON document with `--json`. `provider preview` SHALL also offer `--jsonl`, which prints one JSON object per request. Passing both `--json` and `--jsonl` SHALL exit with code 2. Diagnostics SHALL go to stderr, and amounts SHALL be decimal strings.

#### Scenario: JSONL preview
- **GIVEN** a stored plan with provider items for a synthetic snapshot that permits external processing
- **WHEN** the user runs `repertory provider preview --plan 1 --provider mock --jsonl`
- **THEN** each stdout line parses as one JSON object describing one request
