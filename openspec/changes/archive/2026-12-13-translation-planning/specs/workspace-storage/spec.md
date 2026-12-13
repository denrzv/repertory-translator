# Spec Delta

## MODIFIED Requirements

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

### Requirement: Shared mutation lifecycle
Every mutating command (`import`, `memory build`, `memory import`, `memory evidence`, `memory policy set`, `glossary approve`, `glossary retire`, `plan create`) SHALL: check input and output paths; acquire the workspace lock; create (only where allowed) or open the workspace; check and apply migrations; recover abandoned work; perform its writes; and publish in one final short transaction. Nothing SHALL be written before the lock is held.

#### Scenario: Locked workspace refused by every mutating command
- **GIVEN** a separate process holding the workspace lock
- **WHEN** the user runs each mutating command against that workspace
- **THEN** each exits with code 3, stating that the workspace is in use
- **AND** the workspace database is byte-for-byte unchanged

### Requirement: Unified recovery of abandoned work
After acquiring the lock and before its own writes, every mutating command SHALL remove abandoned `STAGING` snapshots, `STAGING` memory revisions and `STAGING` plans with their rows, and managed temporary files. Recovery SHALL delete only rows of a staging snapshot, revision or plan, checking the staging state in the deleting transaction, and SHALL never change a published snapshot, revision or plan.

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
