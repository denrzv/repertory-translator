# Spec Delta

## MODIFIED Requirements

### Requirement: Subcommands
The root help SHALL list the `import`, `coverage`, `memory`, `glossary` and `plan` subcommands. Each subcommand SHALL support `--help`, reject unknown options with exit code 2, and never prompt for input. A group invoked without a subcommand SHALL print its usage to stderr and exit with code 2.

#### Scenario: Root help lists subcommands
- **WHEN** the user runs `repertory --help`
- **THEN** stdout lists `import`, `coverage`, `memory`, `glossary` and `plan`

#### Scenario: Unknown subcommand option
- **WHEN** the user runs `repertory coverage --bogus`
- **THEN** stderr names `--bogus` as unknown
- **AND** stdout is empty
- **AND** the process exits with code 2

#### Scenario: Nested subcommand help creates nothing
- **GIVEN** an empty working directory
- **WHEN** the user runs `repertory memory --help`, `repertory memory evidence reject --help`, `repertory glossary candidates --help` and `repertory plan preview --help`
- **THEN** each prints usage to stdout and exits with code 0
- **AND** the working directory remains empty

#### Scenario: Group without a subcommand
- **WHEN** the user runs `repertory memory`
- **THEN** usage for `memory` is written to stderr
- **AND** stdout is empty
- **AND** the process exits with code 2

## ADDED Requirements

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
