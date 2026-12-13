# Spec Delta

## MODIFIED Requirements

### Requirement: Subcommands
The root help SHALL list the `import`, `coverage`, `memory` and `glossary` subcommands. Each subcommand SHALL support `--help`, reject unknown options with exit code 2, and never prompt for input. A group invoked without a subcommand SHALL print its usage to stderr and exit with code 2.

#### Scenario: Root help lists subcommands
- **WHEN** the user runs `repertory --help`
- **THEN** stdout lists `import`, `coverage`, `memory` and `glossary`

#### Scenario: Unknown subcommand option
- **WHEN** the user runs `repertory coverage --bogus`
- **THEN** stderr names `--bogus` as unknown
- **AND** stdout is empty
- **AND** the process exits with code 2

#### Scenario: Nested subcommand help creates nothing
- **GIVEN** an empty working directory
- **WHEN** the user runs `repertory memory --help`, `repertory memory evidence reject --help` and `repertory glossary candidates --help`
- **THEN** each prints usage to stdout and exits with code 0
- **AND** the working directory remains empty

#### Scenario: Group without a subcommand
- **WHEN** the user runs `repertory memory`
- **THEN** usage for `memory` is written to stderr
- **AND** stdout is empty
- **AND** the process exits with code 2

## ADDED Requirements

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
