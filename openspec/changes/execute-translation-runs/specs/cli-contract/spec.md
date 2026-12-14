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
`repertory run` SHALL group `start`, `resume`, `reconcile`, `status`, `list` and `rollback`. `run start` SHALL require `--plan` and `--provider`; `run resume` SHALL require `--run` and, for external execution, a fresh `--opt-in`. Only `start`, `resume`, `reconcile` and `rollback` SHALL write to the workspace; `status` and `list` SHALL be read-only.

#### Scenario: Run group help
- **WHEN** the user runs `repertory run --help`
- **THEN** stdout lists `start`, `resume`, `reconcile`, `status`, `list` and `rollback`
- **AND** the process exits with code 0

#### Scenario: Resume requires a fresh opt-in
- **GIVEN** a run with pending external work
- **WHEN** the user runs `repertory run resume --run 1` without `--opt-in`
- **THEN** no external request is dispatched
- **AND** the process exits with code 2

#### Scenario: Run status is read-only
- **GIVEN** a workspace with one run
- **WHEN** the user runs `repertory run status --run 1`
- **THEN** the workspace database is byte-for-byte unchanged
- **AND** the process exits with code 0

### Requirement: Run reconcile command
`repertory run reconcile --run <id> --attempt <id> --decision settle|release [--amount <CUR>:<amt>] --reason <text>` SHALL apply one financial settlement to an unresolved attempt and record the decision, amount and reason. A `settle` decision SHALL require an amount and a non-empty reason SHALL be required; reconciliation SHALL NOT create a translation result.

#### Scenario: Settle requires an amount
- **GIVEN** an unresolved attempt
- **WHEN** the user runs `repertory run reconcile --run 1 --attempt 1 --decision settle`
- **THEN** stderr states that an amount is required
- **AND** the process exits with code 2 and no accounting changes

#### Scenario: Reason is required
- **GIVEN** an unresolved attempt
- **WHEN** the user runs `repertory run reconcile` without `--reason`
- **THEN** stderr states that a reason is required
- **AND** the process exits with code 2 and no accounting changes

#### Scenario: Reconcile records the decision
- **GIVEN** an unresolved charge and a `settle` decision with an amount and reason
- **WHEN** the user runs `repertory run reconcile`
- **THEN** the amount moves from `unresolved` to `settled`
- **AND** the decision, amount and reason are recorded and the accounting is idempotent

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
Every `run` subcommand SHALL print a human-readable result to stdout by default, and exactly one JSON document with `--json`. `run status` SHALL also offer `--jsonl`, one JSON object per work item, and SHALL report the four ledger balances and any unresolved charges with their IDs. Passing both `--json` and `--jsonl` SHALL exit with code 2. Amounts SHALL be decimal strings and diagnostics SHALL NOT contain source text, translations, glossary terms or hints.

#### Scenario: JSON run status
- **GIVEN** a run with work items
- **WHEN** the user runs `repertory run status --run 1 --json`
- **THEN** stdout parses as exactly one JSON document
- **AND** stderr is empty

#### Scenario: Conflicting output options
- **WHEN** the user runs `repertory run status --run 1 --json --jsonl`
- **THEN** the process exits with code 2
