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

### Requirement: Import command
`repertory import` SHALL require `--adapter` (`synthesis`, `jsonl` or `oorep`), `--dataset` and `--input`. It SHALL accept `--workspace`, `--edition`, `--license-evidence`, a repeatable `--rights` and `--json`. On success it SHALL print a summary to stdout and exit 0. The summary covers the snapshot reference, whether the snapshot was newly imported or already registered, the row and reference counts, the anomaly counts by type, the quarantined row and link counts, and the rights.

#### Scenario: Successful import summary in JSON
- **WHEN** the user runs `repertory import --adapter jsonl --dataset synthetic-tree --input examples/rubrics.jsonl --workspace ws --json`
- **THEN** stdout contains exactly one JSON document with `status` `IMPORTED`, the snapshot reference, `rows` 3 and an `anomalies` object
- **AND** stderr is empty
- **AND** the process exits with code 0

#### Scenario: Missing input file
- **WHEN** the user runs `repertory import --adapter jsonl --dataset demo --input does-not-exist.jsonl`
- **THEN** stderr states that the input file does not exist
- **AND** the process exits with code 2

#### Scenario: OOREP adapter accepted
- **GIVEN** a synthetic OOREP-shaped SQLite file containing repertory `publicum`
- **WHEN** the user runs `repertory import --adapter oorep --dataset publicum --input <file> --workspace ws --json`
- **THEN** stdout contains exactly one JSON document with `status` `IMPORTED` and a snapshot reference starting with `publicum:oorep:1:`
- **AND** the process exits with code 0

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

### Requirement: Run command group
`repertory run` SHALL offer only `start`, `resume`, `status`, `reconcile`, `quality` and `export`. Start requires `--plan` and `--provider mock|deepl`. It SHALL flush the published run ID to stderr before execution, keeping stdout for results. Resume requires `--run` and fresh `--opt-in` for pending external work. Start, resume and reconcile hold the workspace lock. Status and quality are read-only. Export writes only its output outside the workspace.

#### Scenario: Run group help
- **WHEN** the user runs `repertory run --help`
- **THEN** stdout lists `start`, `resume`, `status`, `reconcile`, `quality` and `export`
- **AND** the process exits with code 0

#### Scenario: Resume requires a fresh opt-in
- **GIVEN** a run with pending external work
- **WHEN** the user runs `repertory run resume --run 1` without `--opt-in`
- **THEN** no external request is dispatched
- **AND** the process exits with code 2

#### Scenario: Mock resume needs no opt-in
- **GIVEN** a mock run with pending mock work or an interrupted mock attempt
- **WHEN** the user runs `repertory run resume --run 1` without `--opt-in`
- **THEN** the run resumes locally and exits with code 0
- **AND** no external request is sent

#### Scenario: Run status is read-only
- **GIVEN** a workspace with one run
- **WHEN** the user runs `repertory run status --run 1`
- **THEN** the workspace database is byte-for-byte unchanged
- **AND** the process exits with code 0

#### Scenario: Start reports the early run ID on stderr only
- **GIVEN** a fresh workspace with permitted plan 1 and no prior run
- **WHEN** the user runs `repertory run start --plan 1 --provider mock --json`
- **THEN** stderr contains `repertory: run 1 executing` and no source or translation text
- **AND** stdout parses as exactly one JSON document with the run result
- **AND** the process exits with code 0

### Requirement: Paid start preflight
Before starting paid execution on a dispatchable DeepL plan, `run start` SHALL require `--settings`, `--budget <CUR>:<amount>` and a translation-only `--opt-in`; missing or invalid paid preflight options SHALL exit 2 and create no run. `run start` SHALL refuse the dormant OpenAI provider and allow mock offline without budget or opt-in.

#### Scenario: Paid start needs budget and opt-in
- **GIVEN** a dispatchable permitted plan
- **WHEN** the user runs `repertory run start --plan 1 --provider deepl --settings <file>` without budget or opt-in
- **THEN** stderr names the missing budget or opt-in requirement
- **AND** the process exits with code 2 and creates no run

#### Scenario: Dormant OpenAI is refused
- **WHEN** the user runs `repertory run start --plan 1 --provider openai`
- **THEN** the process exits with code 2 and creates no run

### Requirement: Run reconcile command
`repertory run reconcile --run <id> --attempt <id> --decision settle|release [--amount <CUR>:<amt>] --reason <text>` SHALL apply budget-accounting “Owner reconciliation of unresolved charges”. Settlement requires an amount. Accept `position`, `position:sequence`, `position:sequence:OPERATION` or `runId:position:sequence:OPERATION`. Defaults are sequence `1` and operation `TRANSLATE`.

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
- **GIVEN** an `UNRESOLVED` attempt with a held charge and a `release` or `settle` decision with a reason
- **WHEN** the user runs `repertory run reconcile`
- **THEN** accounting is updated idempotently and the unresolved attempt and work item are `FAILED`
- **AND** the run state is recomputed atomically without creating a candidate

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
Every `run` subcommand SHALL print human-readable output by default and exactly one JSON document with `--json`. `run status --json` reports state, scheduled plan items, candidate count, work-item counts by kind and state, failures, the four balances and unresolved charges with IDs and amounts; `run status --jsonl` is not offered. Passing both `--json` and `--jsonl` exits with code 2. Amounts are decimal strings and diagnostics omit source, translation, glossary term and hint text.

#### Scenario: JSON run status
- **GIVEN** a run with work items
- **WHEN** the user runs `repertory run status --run 1 --json`
- **THEN** stdout parses as exactly one JSON document
- **AND** stderr is empty

#### Scenario: Conflicting output options
- **WHEN** the user runs `repertory run status --run 1 --json --jsonl`
- **THEN** the process exits with code 2

### Requirement: Consistent run reads
Each status or export command SHALL read its work counts, balances, holds and any exported candidates and rights in one short SQLite read transaction that ends before file publication.

#### Scenario: Export during execution
- **GIVEN** a writer committing a successful batch while an export reads a run
- **WHEN** the export completes
- **THEN** the coverage summary, rights count and JSONL rows reflect the same committed snapshot

### Requirement: Minimal successful-result JSONL export
`repertory run export --run <id> --output <file> [--json]` SHALL write deterministic UTF-8 JSONL with one object per successful candidate: candidate/run IDs, snapshot reference, row key, target language, target text, origin, provider/model, quality, provenance and a sorted `qualityFlags` array. Omit failed, unresolved and unmatched items. Report partial coverage and redistribution restrictions. Write atomically outside the workspace without overwrites or workspace changes.

#### Scenario: Export writes only successful results
- **GIVEN** a run with one successful translation and one failed item
- **WHEN** `repertory run export --run 1 --output results.jsonl` runs
- **THEN** `results.jsonl` contains exactly one JSONL object for the successful candidate in deterministic order
- **AND** the failed item is absent and the workspace is unchanged

#### Scenario: Export never overwrites
- **GIVEN** an existing file at the output path or an output path inside the workspace
- **WHEN** `repertory run export` runs
- **THEN** it refuses with exit code 2 or 3 as applicable
- **AND** the existing file and workspace are unchanged

#### Scenario: Partial coverage is reported
- **GIVEN** a run with one successful item and one failed or unmatched item
- **WHEN** the run is exported
- **THEN** only the successful candidate is in the JSONL file
- **AND** the summary reports partial coverage and the failed or unmatched accounting

#### Scenario: Unresolved risk exported
- **GIVEN** two successful candidates, one with a SIDE warning and one with no warnings
- **WHEN** the run is exported
- **THEN** both rows retain their creation quality and redistribution rights
- **AND** their qualityFlags arrays are ["SIDE"] and [] respectively

### Requirement: Export rights restriction
As with memory export, a run export SHALL be a local transfer file. The export summary SHALL report the number of exported results whose source snapshot redistribution right is not `PERMITTED` and SHALL state that those results must not be redistributed. Export SHALL NOT omit or upgrade that restriction.

#### Scenario: Non-permitted redistribution is reported
- **GIVEN** a successful result whose source snapshot redistribution right is `UNKNOWN`, `DENIED` or `PERMITTED`
- **WHEN** the run is exported
- **THEN** the summary counts every result whose redistribution right is not `PERMITTED`
- **AND** states that the export is a local transfer file that must not be redistributed for those results

### Requirement: Run export row format and source identity
Each row written by "Minimal successful-result JSONL export" SHALL carry `format` `repertory-run-export-v1` and the source row's `nativeId` with its imported JSON type (number or string). `snapshotRef` plus `rowKey` SHALL remain the row identity, because native IDs may collide. Adding fields keeps the format; renaming, removing or redefining a field requires a new format value.

#### Scenario: Format version and typed native ID
- **GIVEN** a successful candidate for a row imported with integer native ID `7` and another for a row with string native ID `"A-7"`
- **WHEN** the run is exported
- **THEN** each row has `format` `repertory-run-export-v1`
- **AND** their `nativeId` values are the JSON number `7` and the JSON string `"A-7"` respectively

#### Scenario: Colliding native IDs stay distinct rows
- **GIVEN** two successful candidates for different row keys of one snapshot that share the native ID `7`
- **WHEN** the run is exported
- **THEN** the file has two rows with distinct `rowKey` values and the same `nativeId`

#### Scenario: Missing source row
- **GIVEN** a successful candidate whose snapshot has no source row for its row key
- **WHEN** export is attempted
- **THEN** the command exits 3 and no output file is published

### Requirement: Run export readback
An exported file SHALL read back consistently with its summary and run. Its SHA-256 SHALL equal the reported `sha256`, its line count SHALL equal `exported`, and each line SHALL parse as one object. The `(snapshotRef, rowKey, targetLanguage)` keys SHALL be unique and equal those of the run's successful candidates. Exporting an unchanged run again to a new path SHALL produce identical bytes.

#### Scenario: Readback matches the summary
- **GIVEN** a completed synthetic mock run with partial coverage
- **WHEN** it is exported with `--json` and the file is read back
- **THEN** the file's SHA-256 equals the reported `sha256` and its line count equals `exported`
- **AND** its keys are unique, match the successful plan rows and all name the run's snapshot reference

#### Scenario: Repeated export is identical
- **GIVEN** an unchanged run exported once
- **WHEN** it is exported again to a different new path
- **THEN** both files have identical bytes and the same reported `sha256`

### Requirement: External glossary operations disabled
The `run` commands SHALL NOT accept or perform external DeepL glossary lookup, entry retrieval or creation operations in M5 Lite. `--opt-in` SHALL cover translation only; requests requiring an external glossary remain refused rather than dispatched without it or with approved request content altered.

#### Scenario: Glossary operations cannot be opted into
- **WHEN** the user supplies an external glossary operation in `--opt-in`
- **THEN** it is rejected or refused without any external glossary request
- **AND** no glossary resolution state is written

### Requirement: Run quality report

`repertory run quality --run <id> [--limit <n>] [--json]` SHALL report run ID, coverage and failure counts, checked and flagged candidate counts, counts by code and a sample of flagged candidate IDs and codes in export order. The sample limit defaults to 20 and accepts 0 through 20. Reject invalid limits and unknown runs with exit 2. Findings alone exit 0. Omit label text and state that flags are advisory.

#### Scenario: Review cap
- **GIVEN** 25 flagged candidates including one with two codes
- **WHEN** the default report is requested
- **THEN** it lists 20 candidate IDs and counts 25 flagged candidates and 26 code occurrences if all others have one code

#### Scenario: Sampling disabled
- **WHEN** the same report runs with `--limit 0 --json`
- **THEN** stdout contains one JSON document with an empty sample and unchanged totals

#### Scenario: Invalid limit
- **WHEN** the user supplies `--limit 21`
- **THEN** the command exits 2 without producing a report
