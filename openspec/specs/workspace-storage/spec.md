# workspace-storage Specification

## Purpose

Provides the local SQLite workspace that holds imported source data and later derived state. It covers versioned schema migrations, all-or-nothing visibility of imports, exclusive access for mutating commands, ownership of temporary files and protection of the original input files.

## Requirements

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

### Requirement: Migration check before any workspace change
The migration integrity check SHALL run before any operation that could change an existing workspace, including connection pragmas, journal mode changes and checkpoints. A `workspace.sqlite-wal` file, which the application never creates, SHALL be rejected with exit code 3 and left unmodified.

#### Scenario: Altered history in a workspace in WAL mode
- **GIVEN** a workspace switched to WAL journal mode outside the application, whose recorded checksum for migration 1 differs from the bundled script
- **WHEN** an import opens the workspace
- **THEN** the process exits with code 3
- **AND** the workspace directory has the same files with the same bytes as before, and the database is still in WAL mode

#### Scenario: Stale journal beside an altered workspace in WAL mode
- **GIVEN** a workspace in WAL journal mode with altered migration history and an empty or zeroed-header `workspace.sqlite-journal`
- **WHEN** an import opens the workspace
- **THEN** the process exits with code 3
- **AND** every workspace file is byte-for-byte unchanged, and the database is still in WAL mode

#### Scenario: Crash recovery before the history check
- **GIVEN** a workspace left by a crash with a hot rollback journal
- **WHEN** an import opens the workspace
- **THEN** the interrupted transaction is rolled back and the migration history is checked before any journal mode change
- **AND** a compatible workspace opens, and an altered one is rejected with exit code 3

#### Scenario: Pending write-ahead log
- **GIVEN** a workspace whose `workspace.sqlite-wal` file holds uncheckpointed changes
- **WHEN** an import opens the workspace
- **THEN** stderr states that the workspace database has a write-ahead log
- **AND** the process exits with code 3
- **AND** `workspace.sqlite` and `workspace.sqlite-wal` are byte-for-byte unchanged

### Requirement: Enforced referential integrity
Every workspace connection, including read-only connections, SHALL enforce foreign-key constraints. A row that references a missing snapshot, or a parent outside its own snapshot, SHALL be rejected by the store.

#### Scenario: Orphan row rejected by the store
- **GIVEN** an open workspace connection
- **WHEN** a source rubric row is inserted for a snapshot that does not exist
- **THEN** the insert fails with a constraint violation

#### Scenario: Read-only connection enforces foreign keys
- **GIVEN** a migrated workspace
- **WHEN** a reading command such as `coverage` opens it
- **THEN** foreign-key enforcement is on for that connection

### Requirement: All-or-nothing import visibility
An import SHALL become visible to reads only after all of its rows are written and validated. A failed or interrupted import SHALL leave no visible snapshot. Its partial rows SHALL be removed when the failure is handled, or at the latest by the next import that acquires the workspace lock.

#### Scenario: Import rejected after staging
- **GIVEN** an input whose rows are written before a hard validation error is detected
- **WHEN** the import fails
- **THEN** the snapshot is not listed and has no rows in the workspace
- **AND** the process exits with code 3

#### Scenario: Interrupted import is cleaned up
- **GIVEN** a workspace that contains a partially written import and a managed temporary file, left by a process that was killed while holding the workspace lock
- **WHEN** the user runs any `repertory import` into that workspace
- **THEN** the import acquires the lock
- **AND** the partial rows and the temporary file are removed before the new import starts
- **AND** coverage reads never report the partial import

### Requirement: Exclusive workspace lock for mutations
Every command that mutates a workspace SHALL first acquire an exclusive, non-blocking operating-system lock on `workspace.lock` in the workspace directory, and SHALL hold it until it has finished writing, including database creation, migration, cleanup, staging and publishing. If another process holds the lock, the command SHALL fail at once with exit code 3, stating that the workspace is in use, and SHALL change no workspace file, staged row or temporary file.

#### Scenario: Concurrent import refused without harming the active one
- **GIVEN** a separate process that holds the workspace lock and has staged rows and a managed temporary file
- **WHEN** the user runs `repertory import` into the same workspace
- **THEN** stderr states that the workspace is in use by another process
- **AND** stdout is empty
- **AND** the process exits with code 3
- **AND** the other process's staged rows and temporary file are unchanged

### Requirement: Recovery only under the lock
Abandoned staged snapshots and managed temporary files SHALL be removed only by a process that holds the workspace lock. A process that ends for any reason, including being killed, SHALL release the lock without user action.

#### Scenario: Lock released by a crash
- **GIVEN** a process that holds the workspace lock and is then killed
- **WHEN** the user runs `repertory import` into the same workspace
- **THEN** the import succeeds and exits with code 0

### Requirement: Reads without the lock
Reading commands SHALL NOT take the workspace lock or create the lock file, and SHALL see only published snapshots. They SHALL NOT read the workspace as immutable, because an import may be changing it. A workspace database in WAL journal mode or with a `workspace.sqlite-wal` file SHALL be rejected with exit code 3 before SQLite opens it, and SHALL be left unchanged with no file created.

#### Scenario: Coverage during an active import
- **GIVEN** a workspace with one published snapshot and a separate process that holds the lock with a staged snapshot
- **WHEN** the user runs `repertory coverage` for that dataset
- **THEN** the report covers only the published snapshot
- **AND** the process exits with code 0

#### Scenario: Coverage of a workspace in WAL mode
- **GIVEN** a workspace switched to WAL journal mode outside the application, with compatible or incompatible migration history
- **WHEN** the user runs `repertory coverage`
- **THEN** the process exits with code 3
- **AND** the workspace directory has the same files with the same bytes as before, with no `-wal` or `-shm` file created

#### Scenario: Coverage with a pending write-ahead log
- **GIVEN** a workspace whose `workspace.sqlite-wal` file holds uncheckpointed changes
- **WHEN** the user runs `repertory coverage`
- **THEN** stderr states that the workspace database has a write-ahead log
- **AND** the process exits with code 3 and every workspace file is unchanged

### Requirement: Managed temporary files
The application SHALL create temporary files only directly inside the workspace's `tmp` directory, under a reserved name pattern, with an exclusive create that never follows or replaces an existing entry.

#### Scenario: Temporary file confined to the workspace
- **WHEN** a Synthesis-shaped input is imported
- **THEN** no file is created outside the workspace directory

### Requirement: Only application-owned temporary files removed
Cleanup SHALL delete only entries directly in `tmp` that match the reserved pattern and are regular files when inspected without following links. It SHALL leave every other entry, including symbolic links and directories, untouched. Deletion SHALL remove only the directory entry, and SHALL never write to, truncate or follow it.

#### Scenario: Foreign and linked entries survive cleanup
- **GIVEN** a workspace `tmp` directory that contains `notes.txt` and a symbolic link with a reserved temporary name that points to a file outside the workspace
- **WHEN** an import runs cleanup
- **THEN** `notes.txt` and the symbolic link still exist
- **AND** the link's target is unchanged

### Requirement: Short write transactions
Imports, memory builds, memory bundle imports and plan creation SHALL write in bounded batches, each in its own short transaction, and SHALL publish their result in one final short transaction. No transaction SHALL stay open while the application waits on anything other than the workspace database itself.

#### Scenario: Large import is written in batches
- **GIVEN** an input with more rows than one write batch holds
- **WHEN** the import runs
- **THEN** the rows are committed in several transactions
- **AND** the snapshot becomes visible only in the final publishing transaction

#### Scenario: Snapshot import invalidating bundled evidence
- **GIVEN** bundled evidence for a snapshot that disagrees with it, imported before the snapshot
- **WHEN** the snapshot is imported
- **THEN** the invalidations are written in batches under a staging memory revision
- **AND** that revision and the snapshot become visible together in the snapshot's publishing transaction, or neither does

#### Scenario: Large memory build is written in batches
- **GIVEN** a snapshot with more supplied labels than one write batch holds
- **WHEN** memory is built from it
- **THEN** the evidence is committed in several transactions
- **AND** it becomes visible only in the final publishing transaction

#### Scenario: Large plan is written in batches
- **GIVEN** a selection with more scheduled items than one write batch holds
- **WHEN** `repertory plan create` runs
- **THEN** the items, units and effective inputs are committed in several transactions under a staging plan
- **AND** the plan becomes visible to `plan show` and `plan list` only in the final publishing transaction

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

### Requirement: Path safety checked before mutation
Before any mutating step, and again after acquiring the workspace lock, the application SHALL check that the input resolves to a regular file, that its real path is not inside the workspace directory or its `tmp` directory, and that it is not the same file as any existing managed workspace file, through symbolic or hard links. For a missing workspace, the real path of its nearest existing ancestor is used. A failed check SHALL exit with code 2 before anything is created or deleted.

#### Scenario: Workspace aliasing the input
- **GIVEN** a symbolic link `ws/workspace.sqlite` that points to the input file
- **WHEN** the user runs `repertory import --workspace ws` with that input
- **THEN** stderr states that the workspace would alias the input
- **AND** the process exits with code 2
- **AND** the input is unchanged

#### Scenario: Workspace file hard-linked to the input
- **GIVEN** `ws/workspace.sqlite` that is a hard link to the input file
- **WHEN** the user runs `repertory import --workspace ws` with that input
- **THEN** stderr states that the workspace would alias the input
- **AND** the process exits with code 2
- **AND** the input is unchanged

#### Scenario: Input inside the managed temporary directory
- **GIVEN** an input file stored as `ws/tmp/import-00000000-0000-0000-0000-000000000000.sqlite`
- **WHEN** the user runs `repertory import --workspace ws` with that input
- **THEN** stderr states that the input lies inside the workspace
- **AND** the process exits with code 2
- **AND** the input still exists unchanged

#### Scenario: Workspace directory linked to the input's directory
- **GIVEN** a symbolic link `ws` that points to the directory containing the input
- **WHEN** the user runs `repertory import --workspace ws` with that input
- **THEN** the process exits with code 2
- **AND** the input's directory contains no new files

### Requirement: Managed entries are not links
A managed workspace file or the `tmp` directory that exists as a symbolic link SHALL make the workspace unsafe. Mutating commands SHALL reject it with exit code 3 before writing.

#### Scenario: Linked temporary directory
- **GIVEN** a workspace whose `tmp` entry is a symbolic link to another directory
- **WHEN** the user runs `repertory import` into it
- **THEN** stderr states that the workspace layout is unsafe
- **AND** the process exits with code 3
- **AND** the linked directory is unchanged

### Requirement: Shared mutation lifecycle
Every mutating command (`import`, `memory build`, `memory import`, `memory evidence`, `memory policy set`, `glossary approve`, `glossary retire`, `plan create`, `run start`, `run resume`, `run reconcile`) SHALL: check input and output paths; acquire the workspace lock; create or open the workspace where allowed; check and apply migrations; recover abandoned work; perform its writes; and publish in one final short transaction. Nothing SHALL be written before the lock is held.

#### Scenario: Locked workspace refused by every mutating command
- **GIVEN** a separate process holding the workspace lock
- **WHEN** the user runs each mutating command against that workspace
- **THEN** each exits with code 3, stating that the workspace is in use
- **AND** the workspace database is byte-for-byte unchanged

### Requirement: Unified recovery of abandoned work
After acquiring the lock and before its own writes, every mutating command SHALL remove abandoned `STAGING` snapshots, `STAGING` memory revisions, `STAGING` plans and `STAGING` runs with their rows, and managed temporary files. Recovery SHALL delete only rows of a staging snapshot, revision, plan or run, checking the staging state in the deleting transaction, and SHALL never change a published snapshot, revision, plan or run.

#### Scenario: Memory staging recovered by a snapshot import
- **GIVEN** a memory build killed after committing a staged batch
- **WHEN** the user runs `repertory import` into the workspace
- **THEN** the staged memory revision and its rows are removed
- **AND** every published memory revision is unchanged

#### Scenario: Snapshot staging recovered by a memory command
- **GIVEN** an import killed after committing a staged batch
- **WHEN** the user runs `repertory memory policy set` on the workspace
- **THEN** the staged snapshot and its rows are removed
- **AND** every published snapshot is unchanged

#### Scenario: Published work survives a later failure
- **GIVEN** a memory import that published its revision and then failed before exiting
- **WHEN** `repertory memory build` and `repertory import` run next
- **THEN** the imported revision and its evidence are still published and unchanged

#### Scenario: Plan staging recovered by another command
- **GIVEN** a `plan create` killed after committing a staged batch of items
- **WHEN** the user runs `repertory glossary approve` on the workspace
- **THEN** the staged plan and its items are removed
- **AND** every published plan, its items, every translation unit and every effective input are unchanged

#### Scenario: Killed plan creation leaves no visible plan
- **GIVEN** a `plan create` killed after committing a staged batch of items
- **WHEN** the user runs `repertory plan list`
- **THEN** the staged plan is not listed

#### Scenario: Run staging recovered by another command
- **GIVEN** a `run start` killed after committing a staged run and its work items
- **WHEN** the user runs `repertory glossary approve` on the workspace
- **THEN** the staged run and its rows are removed
- **AND** every published run is unchanged

### Requirement: Run writes in grouped short transactions
Run creation SHALL stage the run and its work items, verify complete staged work-item membership, and publish the run with its initial budget reservation in one final short transaction. Each external operation SHALL write in exactly two short transactions, a pre-dispatch transaction and a post-response transaction, and no transaction SHALL stay open while the application waits on a provider.

#### Scenario: No transaction spans an HTTP call
- **GIVEN** a run dispatching a request to a slow provider
- **WHEN** the request is in flight
- **THEN** no workspace transaction is open
- **AND** the pre-dispatch attempt was committed before the send, while the outcome, candidate and usage writes commit only after the response arrives

### Requirement: Indexed execution reads and additive indexes
Execution storage SHALL provide indexed reads by work-item identity, pending dispatch work items and run state, plus run-and-row-scoped selection-history reads, instead of loading all work items or scanning growing history after each response. Schema migration `V006__execution_indexes.sql` SHALL add only additive indexes for these queries without changing existing tables, rows or triggers.

#### Scenario: Indexed work-item state and pending queries
- **GIVEN** a migrated M5 workspace
- **WHEN** pending dispatch work items or work-item state existence is queried
- **THEN** the query plan uses the indexed work-item state index
- **AND** only the requested or matching rows are returned

#### Scenario: Run-scoped selection history lookup
- **GIVEN** a row with a long active-translation history across earlier runs
- **WHEN** selection duplicate detection runs for a new run
- **THEN** it is scoped by run and row through the selection-history index
- **AND** the next selection sequence reads at most one row
