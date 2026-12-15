# Spec Delta

## MODIFIED Requirements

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

## ADDED Requirements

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
