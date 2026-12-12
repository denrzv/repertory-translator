# Spec Delta

## MODIFIED Requirements

### Requirement: Workspace location
Commands that use stored data SHALL accept `--workspace <dir>`, defaulting to `./workspace`. The workspace database is `workspace.sqlite` inside that directory. Only `repertory import` and `repertory memory import` SHALL create a missing workspace directory or database. Other commands SHALL fail with exit code 3 when the workspace does not exist, and SHALL create nothing.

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

#### Scenario: Memory import creates the workspace
- **GIVEN** a valid memory bundle and a path that does not exist
- **WHEN** the user runs `repertory memory import --workspace <path> --input bundle.jsonl`
- **THEN** `<path>/workspace.sqlite` exists afterwards and holds the bundled evidence

#### Scenario: Memory build does not create a workspace
- **GIVEN** a path that does not exist
- **WHEN** the user runs `repertory memory build --workspace <path> --dataset demo`
- **THEN** the process exits with code 3
- **AND** the path still does not exist

### Requirement: Short write transactions
Imports, memory builds and memory bundle imports SHALL write in bounded batches, each in its own short transaction, and SHALL publish their result in one final short transaction. No transaction SHALL stay open while the application waits on anything other than the workspace database itself.

#### Scenario: Large import is written in batches
- **GIVEN** an input with more rows than one write batch holds
- **WHEN** the import runs
- **THEN** the rows are committed in several transactions
- **AND** the snapshot becomes visible only in the final publishing transaction

#### Scenario: Large memory build is written in batches
- **GIVEN** a snapshot with more supplied labels than one write batch holds
- **WHEN** memory is built from it
- **THEN** the evidence is committed in several transactions
- **AND** it becomes visible only in the final publishing transaction

### Requirement: Input files are never modified
The application SHALL open source inputs and memory bundles only for reading. It SHALL NOT write, create, rename or delete files outside the workspace directory, except that `repertory memory export` SHALL create its named output file and one temporary file beside it. It SHALL reject an input whose file identity, size, modification time or digest changes during the import, with exit code 3.

#### Scenario: Input digest unchanged by import
- **GIVEN** a valid input file with a recorded SHA-256 digest, in a directory that does not contain the workspace
- **WHEN** the import completes
- **THEN** the input's SHA-256 digest, size and modification time are unchanged
- **AND** the input's directory contains no new files

#### Scenario: Input replaced during import
- **GIVEN** an input that is replaced by renaming another file over it after reading starts
- **WHEN** the import finishes reading
- **THEN** stderr states that the source changed during import
- **AND** no snapshot is published
- **AND** the process exits with code 3

#### Scenario: Export writes only its output
- **GIVEN** an empty output directory outside the workspace
- **WHEN** the user runs `repertory memory export --output <dir>/memory.jsonl`
- **THEN** the output directory contains exactly `memory.jsonl`
