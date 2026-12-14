# Spec Delta

## MODIFIED Requirements

### Requirement: Subcommands
The root help SHALL list the `import`, `coverage`, `memory`, `glossary`, `plan`, `provider` and `run` subcommands. Each subcommand SHALL support `--help`, reject unknown options with exit code 2, and never prompt for input. A group invoked without a subcommand SHALL print its usage to stderr and exit with code 2.

#### Scenario: Root help lists subcommands
- **WHEN** the user runs `repertory --help`
- **THEN** stdout lists `import`, `coverage`, `memory`, `glossary`, `plan`, `provider` and `run`

#### Scenario: Unknown subcommand option
- **WHEN** the user runs `repertory coverage --bogus`
- **THEN** stderr names `--bogus` as unknown
- **AND** stdout is empty
- **AND** the process exits with code 2

#### Scenario: Nested subcommand help creates nothing
- **GIVEN** an empty working directory
- **WHEN** the user runs `repertory memory --help`, `repertory memory evidence reject --help`, `repertory glossary candidates --help`, `repertory plan preview --help`, `repertory provider preview --help` and `repertory run start --help`
- **THEN** each prints usage to stdout and exits with code 0
- **AND** the working directory remains empty

#### Scenario: Group without a subcommand
- **WHEN** the user runs `repertory memory`
- **THEN** usage for `memory` is written to stderr
- **AND** stdout is empty
- **AND** the process exits with code 2

## ADDED Requirements

### Requirement: Run command group
`repertory run` SHALL group `start`, `resume`, `status`, `list` and `rollback`. `run start` SHALL require `--plan` and `--provider` and accept `--settings`, `--concurrency`, `--max-attempts`, `--budget`, `--opt-in` and `--workspace`. `run resume` SHALL require `--run`. Only `start`, `resume` and `rollback` SHALL write to the workspace; `status` and `list` SHALL be read-only. No `run` subcommand SHALL read a credential environment variable unless it is about to dispatch.

#### Scenario: Run group help
- **WHEN** the user runs `repertory run --help`
- **THEN** stdout lists `start`, `resume`, `status`, `list` and `rollback`
- **AND** the process exits with code 0

#### Scenario: Run status is read-only
- **GIVEN** a workspace with one run
- **WHEN** the user runs `repertory run status --run 1`
- **THEN** the workspace database is byte-for-byte unchanged
- **AND** the process exits with code 0

### Requirement: Run start refuses a non-dispatchable plan
`run start` SHALL refuse, with exit code 3 and no run created, a plan that has `PROVIDER` items whose remote translation is not `ELIGIBLE` because the snapshot's recorded external-processing right is not `PERMITTED`, naming the reason. A memory-only plan SHALL run as a local-only run with no external dispatch.

#### Scenario: Unpermitted plan refused
- **GIVEN** a stored plan with `PROVIDER` items for a snapshot whose external-processing right is `UNKNOWN`
- **WHEN** the user runs `repertory run start --plan 1 --provider deepl --settings <file>`
- **THEN** no run is created
- **AND** stderr states the reason and the process exits with code 3

#### Scenario: Memory-only plan runs locally
- **GIVEN** a memory-only plan with `MEMORY` and `UNMATCHED` items
- **WHEN** the user runs `repertory run start --plan 1 --provider mock`
- **THEN** a run is created
- **AND** it performs no external dispatch and needs no reservation or opt-in

### Requirement: Run output
Every `run` subcommand SHALL print a human-readable result to stdout by default, and exactly one JSON document with `--json`. `run status` SHALL also offer `--jsonl`, one JSON object per work item. Passing both `--json` and `--jsonl` SHALL exit with code 2. Diagnostics SHALL go to stderr, amounts SHALL be decimal strings, and diagnostics SHALL NOT contain source text, translations, glossary terms or hints.

#### Scenario: JSON run status
- **GIVEN** a run with work items
- **WHEN** the user runs `repertory run status --run 1 --json`
- **THEN** stdout parses as exactly one JSON document
- **AND** stderr is empty

#### Scenario: Conflicting output options
- **WHEN** the user runs `repertory run status --run 1 --json --jsonl`
- **THEN** the process exits with code 2
