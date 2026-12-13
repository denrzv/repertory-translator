## MODIFIED Requirements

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

## ADDED Requirements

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
