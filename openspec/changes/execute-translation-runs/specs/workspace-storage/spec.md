# Spec Delta

## MODIFIED Requirements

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

## ADDED Requirements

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
