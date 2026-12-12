# Spec Delta

## Purpose

Provides the local SQLite workspace that holds imported source data and later derived state. It covers versioned schema migrations, all-or-nothing visibility of imports and protection of the original input files.

## ADDED Requirements

### Requirement: Workspace location
Commands that use stored data SHALL accept `--workspace <dir>`, defaulting to `./workspace`. The workspace database is `workspace.sqlite` inside that directory. Only `repertory import` SHALL create a missing workspace directory or database. Commands that only read SHALL fail with exit code 3 when the workspace does not exist, and SHALL create nothing.

#### Scenario: Import creates the workspace
- **GIVEN** a directory that contains no `workspace` subdirectory
- **WHEN** the user runs `repertory import` there with a valid input and no `--workspace` option
- **THEN** `./workspace/workspace.sqlite` exists afterwards

#### Scenario: Reading from a missing workspace
- **GIVEN** a path that does not exist
- **WHEN** the user runs `repertory coverage --workspace <path> --dataset demo`
- **THEN** stderr states that no workspace was found at that path
- **AND** the process exits with code 3
- **AND** the path still does not exist

### Requirement: Versioned schema migrations
The workspace schema SHALL evolve only through numbered migrations, applied in ascending order, each at most once. Each applied migration SHALL be recorded with its version and a checksum of its script. Opening an up-to-date workspace SHALL change nothing.

#### Scenario: New workspace is migrated
- **WHEN** a workspace is created
- **THEN** every bundled migration is applied in ascending order
- **AND** each is recorded with its version and checksum

#### Scenario: Reopening a current workspace
- **GIVEN** a workspace with every bundled migration applied
- **WHEN** a command opens it again
- **THEN** no migration is applied
- **AND** the recorded migration history is unchanged

### Requirement: Migration integrity
The application SHALL refuse a workspace when an applied migration's recorded checksum differs from the bundled script, or when the workspace records a migration version the application does not know. It SHALL exit with code 3 and leave the workspace unmodified.

#### Scenario: Altered migration history
- **GIVEN** a workspace whose recorded checksum for migration 1 differs from the bundled script
- **WHEN** any command opens the workspace
- **THEN** stderr names the mismatching migration version
- **AND** the process exits with code 3
- **AND** the workspace file is byte-for-byte unchanged

#### Scenario: Workspace from a newer application version
- **GIVEN** a workspace that records a migration version higher than any bundled migration
- **WHEN** any command opens the workspace
- **THEN** stderr states that the workspace requires a newer application version
- **AND** the process exits with code 3
- **AND** the workspace file is byte-for-byte unchanged

### Requirement: Enforced referential integrity
Every workspace connection SHALL enforce foreign-key constraints. A row that references a missing snapshot, or a parent outside its own snapshot, SHALL be rejected by the store.

#### Scenario: Orphan row rejected by the store
- **GIVEN** an open workspace connection
- **WHEN** a source rubric row is inserted for a snapshot that does not exist
- **THEN** the insert fails with a constraint violation

### Requirement: All-or-nothing import visibility
An import SHALL become visible to reads only after all of its rows are written and validated. A failed or interrupted import SHALL leave no visible snapshot. Its partial rows SHALL be removed when the failure is handled, or at the latest by the next import into the same workspace.

#### Scenario: Import rejected after staging
- **GIVEN** an input whose rows are written before a hard validation error is detected
- **WHEN** the import fails
- **THEN** the snapshot is not listed and has no rows in the workspace
- **AND** the process exits with code 3

#### Scenario: Interrupted import is cleaned up
- **GIVEN** a workspace that contains a partially written import, left by a terminated process
- **WHEN** the user runs any `repertory import` into that workspace
- **THEN** the partial rows are removed before the new import starts
- **AND** coverage reads never report the partial import

### Requirement: Short write transactions
Imports SHALL write in bounded batches, each in its own short transaction, and SHALL publish the completed snapshot in one final short transaction. No transaction SHALL stay open while the application waits on anything other than the workspace database itself.

#### Scenario: Large import is written in batches
- **GIVEN** an input with more rows than one write batch holds
- **WHEN** the import runs
- **THEN** the rows are committed in several transactions
- **AND** the snapshot becomes visible only in the final publishing transaction

### Requirement: Input files are never modified
The application SHALL open source inputs read-only and SHALL NOT write, create or delete files next to them. It SHALL refuse a workspace database path that resolves to the same file as the input, including through symbolic links.

#### Scenario: Input digest unchanged by import
- **GIVEN** a valid input file with a recorded SHA-256 digest, in a directory that does not contain the workspace
- **WHEN** the import completes
- **THEN** the input's SHA-256 digest, size and modification time are unchanged
- **AND** the input's directory contains no new files

#### Scenario: Workspace aliasing the input
- **GIVEN** a symbolic link `ws/workspace.sqlite` that points to the input file
- **WHEN** the user runs `repertory import --workspace ws` with that input
- **THEN** stderr states that the workspace would alias the input
- **AND** the process exits with code 2
- **AND** the input is unchanged
