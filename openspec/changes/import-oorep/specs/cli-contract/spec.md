# Spec Delta

## MODIFIED Requirements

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
