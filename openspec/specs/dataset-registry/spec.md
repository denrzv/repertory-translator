# dataset-registry Specification

## Purpose

Registers each imported source as an immutable, checksummed snapshot of a named dataset. It records the metadata and the separate rights decisions that later stages use to decide what they may reuse, transmit or redistribute.

## Requirements

### Requirement: Dataset identifiers
Every import SHALL name its dataset with `--dataset <id>`. The ID SHALL match `[a-z0-9][a-z0-9-]{0,62}`. An invalid or missing dataset ID SHALL be rejected with exit code 2 before the input is read.

#### Scenario: Invalid dataset identifier
- **WHEN** the user runs `repertory import --adapter jsonl --dataset "Bad ID" --input rubrics.jsonl`
- **THEN** stderr states that the dataset ID is invalid
- **AND** the process exits with code 2
- **AND** no workspace is created

### Requirement: Snapshot identity
A snapshot SHALL be identified by its dataset ID, the SHA-256 digest of the input file, the adapter ID and the adapter version. Its public reference SHALL be `<dataset>:<adapter>:<adapter-version>:<sha256>`, with the full 64-digit lowercase hexadecimal digest, so that it is deterministic for identical inputs and cannot collide for different ones. Commands that accept a snapshot reference SHALL require the full reference.

#### Scenario: Deterministic snapshot reference
- **GIVEN** two empty workspaces
- **WHEN** the same input file is imported into each with the same dataset ID and adapter
- **THEN** both imports report the same snapshot reference
- **AND** the reference ends with the input's full 64-digit SHA-256 digest

#### Scenario: Inputs with a common digest prefix
- **GIVEN** two snapshots of dataset `demo` whose input digests share their first 16 hexadecimal digits
- **WHEN** both are registered
- **THEN** their references differ
- **AND** `repertory coverage --dataset demo --snapshot <reference>` selects exactly the named one

#### Scenario: Abbreviated reference
- **GIVEN** a registered snapshot of dataset `demo`
- **WHEN** the user passes its reference truncated to 16 digest digits to `--snapshot`
- **THEN** stderr states that the snapshot is unknown and lists the available references
- **AND** the process exits with code 2

### Requirement: Snapshot metadata
Each registered snapshot SHALL record:
- the full SHA-256 digest and byte size of the input
- the input's file name without its directory
- the adapter ID and version, the structure kind and the source language
- the edition and license evidence, both "unknown" unless given with `--edition` and `--license-evidence`
- a fingerprint of the source schema, the UTC import time and the row counts

#### Scenario: Metadata of a registered snapshot
- **GIVEN** the synthetic Synthesis fixture imported with `--edition test-1`
- **WHEN** the user runs `repertory coverage --json` for that dataset
- **THEN** the snapshot section includes the digest, size, file name, adapter ID and version, structure kind `EXPLICIT_PARENT`, source language `en`, edition `test-1`, license evidence `unknown` and the row count

#### Scenario: Absolute input path not stored
- **GIVEN** an input at an absolute path that contains a home directory
- **WHEN** it is imported
- **THEN** the workspace and the command output contain the file name but not the directory path

### Requirement: Separate rights decisions
Each snapshot SHALL record three independent decisions: external processing, cross-dataset reuse and redistribution. Each is `PERMITTED`, `DENIED` or `UNKNOWN`, defaults to `UNKNOWN`, and can be set at import with a repeatable `--rights <decision>=<value>` option. `UNKNOWN` SHALL be reported as not permitted, which limits the snapshot to local-only analysis.

#### Scenario: Default rights
- **WHEN** a snapshot is imported without `--rights`
- **THEN** all three decisions are recorded as `UNKNOWN`
- **AND** the import summary reports each one as not permitted

#### Scenario: One decision granted
- **WHEN** a snapshot is imported with `--rights external-processing=permitted`
- **THEN** external processing is recorded as `PERMITTED`
- **AND** cross-dataset reuse and redistribution remain `UNKNOWN`

#### Scenario: Malformed rights option
- **WHEN** the user passes `--rights resale=yes`
- **THEN** stderr names the invalid decision or value
- **AND** the process exits with code 2

### Requirement: Idempotent registration
Importing an input whose snapshot identity is already registered SHALL NOT create a snapshot or change stored rows. If the input passes the source stability checks, it SHALL report the existing snapshot reference and exit with code 0. If the given `--edition`, `--license-evidence` or `--rights` values differ from the recorded ones, the import SHALL be rejected with exit code 2, because M1 cannot amend registered metadata.

#### Scenario: Repeated identical import
- **GIVEN** a snapshot imported from `fixture.jsonl`
- **WHEN** the same file is imported again with the same dataset ID, adapter and options
- **THEN** the output reports the existing snapshot reference as already registered
- **AND** the workspace still contains exactly one snapshot for that dataset
- **AND** the process exits with code 0

#### Scenario: Repeated import with different rights
- **GIVEN** a snapshot imported without `--rights`
- **WHEN** the same file is imported again with `--rights redistribution=permitted`
- **THEN** stderr states that registered metadata cannot be changed by re-import
- **AND** the recorded rights are unchanged
- **AND** the process exits with code 2

### Requirement: Stability checked before reporting a registered snapshot
Before reporting an already registered snapshot, the import SHALL apply the same source stability checks as a new import: the adapter's stability check before and after the first input fingerprint, then a second full fingerprint (SHA-256 digest, size, file identity and modification time) that SHALL equal the first, and the adapter's stability check again. A failed check SHALL exit with code 3, with empty stdout, no reported reference and no workspace change.

#### Scenario: Input changes while an already registered snapshot is checked
- **GIVEN** a snapshot imported from `fixture.jsonl`
- **WHEN** the same file is imported again and its content changes between the first and the second fingerprint
- **THEN** stderr states that the source changed during import
- **AND** stdout is empty
- **AND** the workspace still contains exactly one snapshot for that dataset, unchanged
- **AND** the process exits with code 3

### Requirement: Snapshots are immutable
A registered snapshot's metadata and rows SHALL never be modified or replaced. An input with a different digest SHALL be registered as a new snapshot of the same dataset, and existing snapshots stay unchanged.

#### Scenario: Changed input becomes a new snapshot
- **GIVEN** a snapshot of dataset `demo` imported from one fixture file
- **WHEN** a fixture with one changed label is imported as dataset `demo`
- **THEN** dataset `demo` has two snapshots with different references
- **AND** the first snapshot's rows and content digest are unchanged

#### Scenario: Cleanup never touches a published snapshot
- **GIVEN** a published snapshot of dataset `demo`
- **WHEN** the store is asked to discard it, or an import fails after its publish transaction committed
- **THEN** the discard is refused before any row is deleted
- **AND** the snapshot's metadata, rows, derived paths and anomalies are unchanged
- **AND** an identical re-import reports it as already registered

#### Scenario: Abandoned staging is still removed
- **GIVEN** a workspace with one published snapshot and one abandoned `STAGING` snapshot
- **WHEN** the next import acquires the workspace lock
- **THEN** the staging snapshot and all its rows are removed
- **AND** the published snapshot is unchanged

### Requirement: Content digest over logical content
Each published snapshot SHALL record a content digest that identifies its logical content as the adapter read it: the header fields, the source records in source order, the derived paths, eligibility and anomalies. The content digest SHALL NOT include the input file's SHA-256 digest, its size or name, the rights, edition, license evidence, import time or any workspace identifier. Physical identity SHALL remain in the snapshot identity and reference, which keep the input digest.

#### Scenario: Same logical content in different file bytes
- **GIVEN** two Synthesis-shaped files with the same rows and rowids that differ in their bytes, one built with page size 4096 and the other with page size 8192 and a different `user_version`
- **WHEN** both are imported as dataset `demo` into one workspace
- **THEN** dataset `demo` has two snapshots with different references
- **AND** both snapshots have the same content digest

#### Scenario: Content digest ignores registration metadata
- **GIVEN** the same input imported into two empty workspaces, once with `--edition a --rights external-processing=permitted` and once without options, from copies with different file names
- **WHEN** both imports complete
- **THEN** both snapshots have the same content digest
