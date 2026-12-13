# memory-interchange Specification

## Purpose

Moves translation memory between local workspaces as a versioned, deterministic bundle that keeps provenance, rights, statuses and decision history, and whose import can only keep or narrow reuse permissions.

## Requirements

### Requirement: Bundle format
A memory bundle SHALL be UTF-8 JSONL: a header line with the format name `repertory-memory-bundle`, format version 1, the key (`tm-key-v1`), evidence identity (`tm-evidence-id-v1`), evidence (`tm-evidence-v1`), upstream (`upstream-v1`) and agreement (`agree-v1`) versions and the record count; one line per evidence entry ordered by evidence ID; and a trailer with the record count and the SHA-256 of all preceding bytes. It SHALL contain no timestamps of the export and no workspace path.

#### Scenario: Deterministic export
- **GIVEN** an unchanged workspace
- **WHEN** it is exported twice to two new files
- **THEN** both files are byte-identical

### Requirement: Bundle record content
Each record SHALL carry the evidence ID, origin, quality state, dataset ID, snapshot reference, row key and native ID, source and target language, path kind, source scope, verbatim source text, ancestor source texts and target text, literal upstream tag and its `upstream-v1` class, reuse scope and the three rights decisions of the source snapshot. The digest of a bundle an entry was imported from SHALL stay local.

#### Scenario: Provenance preserved
- **GIVEN** evidence rejected with reason `wrong polarity`
- **WHEN** it is exported
- **THEN** its record contains its snapshot reference, row key, upstream tag, rights and the rejection with its reason

### Requirement: Bundle record history
Each record SHALL carry its automatic flag assessments with their rule versions, and its manual decision history with kinds, reasons and times, each in its per-entry recorded sequence, which import preserves. Import SHALL add assessments and decisions only for entries it adds, and SHALL reject a bundled assessment that differs from a local one for the same entry and rule version.

#### Scenario: Assessments travel
- **GIVEN** evidence assessed under `tm-evidence-v1` with the flag `NO_CYRILLIC`
- **WHEN** it is exported and imported into an empty workspace
- **THEN** the imported entry has the same assessment and status

### Requirement: Mandatory deterministic assessment
Every record SHALL carry exactly one assessment under `tm-evidence-v1`. Import SHALL reject, with exit code 3 and no visible change, a record without it, whether or not its snapshot is published locally.

#### Scenario: Empty assessment array for a quarantined row
- **GIVEN** a local snapshot whose row is quarantined, and a bundle record for that row whose assessment array was emptied and whose digest was recomputed
- **WHEN** it is imported
- **THEN** stderr names the missing `tm-evidence-v1` assessment
- **AND** no evidence or revision is added
- **AND** the process exits with code 3

#### Scenario: Empty assessment array for an absent snapshot
- **GIVEN** a bundle record whose snapshot is not in the importing workspace, whose assessment array was emptied and whose digest was recomputed
- **WHEN** it is imported
- **THEN** the import is rejected with exit code 3

### Requirement: Deterministic flags are recomputed
The flags of a record's `tm-evidence-v1` assessment other than `QUARANTINED_SOURCE` SHALL equal those `tm-evidence-v1` computes from the record's own source and target text; otherwise import SHALL be rejected with exit code 3. `QUARANTINED_SOURCE` SHALL be checked against the local row when the snapshot is published locally, and is otherwise taken as supplied.

#### Scenario: Removed deterministic flag
- **GIVEN** a bundle record whose target text has no Cyrillic letter, whose `NO_CYRILLIC` flag was removed and whose digest was recomputed
- **WHEN** it is imported
- **THEN** the import is rejected with exit code 3

### Requirement: Export command
`repertory memory export` SHALL require `--output <file>` and accept a repeatable `--source-dataset`, `--narrow-scope dataset:<id>`, `--workspace` and `--json`. It SHALL refuse an existing output path and any path inside the workspace with exit code 2.

#### Scenario: Existing output refused
- **GIVEN** a file at `out.jsonl`
- **WHEN** the user exports to `out.jsonl`
- **THEN** stderr states that the output exists
- **AND** the existing file is unchanged
- **AND** the process exits with code 2

### Requirement: Export never replaces a file
Export SHALL write a temporary file in the output directory and publish it only when complete, by an operation that fails if the destination exists. It SHALL never replace an existing file. If the destination appears during the export, it SHALL exit with code 3, leave that file unchanged and remove its temporary file.

#### Scenario: Destination created during export
- **GIVEN** an export that is writing its temporary file
- **WHEN** another process creates `out.jsonl` before the export publishes
- **THEN** stderr states that the output exists
- **AND** the other process's `out.jsonl` is unchanged
- **AND** no temporary file remains
- **AND** the process exits with code 3

#### Scenario: Failed export leaves no file
- **GIVEN** an export that fails while writing
- **WHEN** the command ends
- **THEN** neither the output file nor its temporary file exists

### Requirement: Export narrows and never broadens
`--narrow-scope dataset:<id>` SHALL set the scope of exported `ANY_DATASET` entries to `DATASET:<id>` and SHALL omit entries whose scope does not permit that dataset. No export option SHALL produce a scope broader than the stored one.

#### Scenario: Narrowing an unrestricted entry
- **GIVEN** evidence with scope `ANY_DATASET` and evidence with scope `DATASET:a`
- **WHEN** memory is exported with `--narrow-scope dataset:b`
- **THEN** the first record has scope `DATASET:b`
- **AND** the second is omitted and counted as excluded by scope

### Requirement: Export omits invalidated evidence
Export SHALL omit every entry whose status is `INVALIDATED` at the revision read, and its summary SHALL count them as invalidated, so evidence that disagrees with a local snapshot never travels with its disputed rights.

#### Scenario: Invalidated entry not exported
- **GIVEN** an entry invalidated when its snapshot was registered
- **WHEN** memory is exported
- **THEN** the bundle contains no record for it
- **AND** the summary counts one invalidated entry

### Requirement: Export rights notice
The export summary SHALL report the number of exported entries whose source redistribution right is not `PERMITTED`, and state that the bundle is a local transfer file that must not be redistributed for those entries.

#### Scenario: Unknown redistribution rights
- **GIVEN** evidence from a snapshot imported without `--rights`
- **WHEN** it is exported
- **THEN** the summary counts it as not permitted for redistribution and prints the notice

### Requirement: Import validation
`repertory memory import --input <file>` SHALL take the workspace lock and reject, with exit code 3 and no visible change, a bundle with an unknown format or version, an unknown rule version, a digest or count mismatch, a malformed record, an origin other than `SUPPLIED_LABEL`, an evidence ID that does not match its content, or a duplicate evidence ID. It SHALL apply the input path-safety checks of an import, never modify the bundle, and create a missing workspace.

#### Scenario: Tampered bundle
- **GIVEN** a bundle in which one target text was edited
- **WHEN** it is imported
- **THEN** stderr states that the bundle digest does not match
- **AND** no evidence is added
- **AND** the process exits with code 3

#### Scenario: Bundle inside the workspace
- **GIVEN** a bundle stored at `ws/tmp/memory.jsonl`
- **WHEN** the user runs `repertory memory import --workspace ws --input ws/tmp/memory.jsonl`
- **THEN** stderr states that the input lies inside the workspace
- **AND** the process exits with code 2

#### Scenario: Future format version
- **GIVEN** a bundle header with format version 2
- **WHEN** it is imported
- **THEN** stderr names the unsupported version
- **AND** the process exits with code 3

### Requirement: Bundle stable during import
Import SHALL validate and import a private copy taken while hashing, and SHALL reject the import with exit code 3 if the bundle's file identity, size, modification time or digest changes before publication.

#### Scenario: Bundle modified during import
- **GIVEN** a valid bundle that is rewritten after its private copy was validated and before publication
- **WHEN** the import checks the bundle again
- **THEN** stderr states that the input changed during import
- **AND** no evidence or revision becomes visible
- **AND** the process exits with code 3

### Requirement: Local trust policies are not transferred
Bundles SHALL NOT contain evidence policies. Imported evidence SHALL be capped by the importing workspace's policy for its source dataset, or the default policy when none exists. Import SHALL reject a record whose upstream class differs from its tag's `upstream-v1` class.

#### Scenario: Trust does not travel
- **GIVEN** workspace W1 with a policy for `mem-a` capping `MISSING` at `NONE`, and untagged `mem-a` evidence
- **WHEN** its bundle is imported into an empty workspace W2 and a matching row is looked up there
- **THEN** the bundle contains no policy
- **AND** the evidence in W2 has cap `HINT`

#### Scenario: Altered class
- **GIVEN** a bundle record tagged `7.0 text` whose class was edited to `PATH` and whose digest was recomputed
- **WHEN** it is imported
- **THEN** the import is rejected with exit code 3

### Requirement: Bundled rights and scope are consistent
Import SHALL reject, with exit code 3 and no visible change, a record whose reuse scope its own rights do not allow: unless cross-dataset reuse is `PERMITTED`, the scope SHALL be exactly `DATASET:<its source dataset>`. With `PERMITTED`, the scope may be `ANY_DATASET` or any single `DATASET:<id>`.

#### Scenario: Unknown rights claiming any dataset
- **GIVEN** a bundle record with cross-dataset reuse `UNKNOWN` and scope `ANY_DATASET`, with a recomputed digest
- **WHEN** it is imported
- **THEN** stderr names the inconsistent scope
- **AND** the process exits with code 3

#### Scenario: Denied rights scoped to another dataset
- **GIVEN** a record from dataset `a` with cross-dataset reuse `DENIED` and scope `DATASET:b`
- **WHEN** it is imported
- **THEN** the import is rejected with exit code 3

### Requirement: Reconciliation with local snapshots
When a record's snapshot reference is published in the importing workspace, its dataset ID, row key, native ID, source text, ancestor texts, supplied label, upstream tag and rights SHALL equal the local snapshot's values, and its scope SHALL be no broader than the local rights allow; otherwise the import SHALL be rejected with exit code 3. Records whose snapshot is absent SHALL be counted as unverified provenance.

#### Scenario: Rights broader than the local snapshot
- **GIVEN** a local snapshot of dataset `a` with cross-dataset reuse `UNKNOWN`, and a bundle record for it claiming `PERMITTED` and `ANY_DATASET`
- **WHEN** it is imported
- **THEN** stderr states that the record disagrees with the local snapshot
- **AND** no evidence is added
- **AND** the process exits with code 3

#### Scenario: Provenance disagrees with the local snapshot
- **GIVEN** a bundle record whose supplied label differs from the local snapshot's label for that row
- **WHEN** it is imported
- **THEN** the import is rejected with exit code 3

#### Scenario: Snapshot not present locally
- **GIVEN** a valid bundle whose snapshots are not in the importing workspace
- **WHEN** it is imported
- **THEN** the summary counts its records as unverified provenance

### Requirement: Context and quarantine reconciliation
When a record's snapshot is published locally, its path kind, source scope and ancestor texts SHALL equal the local row's, and its `tm-evidence-v1` assessment SHALL equal the flags `tm-evidence-v1` computes for the local row, so it carries `QUARANTINED_SOURCE` exactly when the local row is quarantined; otherwise the import SHALL be rejected with exit code 3.

#### Scenario: Missing quarantine flag
- **GIVEN** a local row that is quarantined, and a bundle record for it whose assessment lacks `QUARANTINED_SOURCE`
- **WHEN** it is imported
- **THEN** the import is rejected with exit code 3

#### Scenario: Altered context
- **GIVEN** a bundle record whose ancestor texts or path kind differ from the local row's
- **WHEN** it is imported
- **THEN** the import is rejected with exit code 3

### Requirement: Snapshot registered after a bundle import
When `repertory import` publishes a snapshot that stored evidence names, it SHALL compare each such entry with the snapshot as bundle import reconciles a record, and invalidate each entry that disagrees in a memory revision of kind `IMPORT` published in the same transaction as the snapshot. When none disagrees, no revision SHALL be appended. Either import order SHALL leave no evidence with permissions broader than the local snapshot allows.

#### Scenario: Bundle imported before its snapshot claims broader rights
- **GIVEN** a workspace that imported a bundle record for snapshot S claiming cross-dataset reuse `PERMITTED` and scope `ANY_DATASET`, while S is not yet registered
- **WHEN** S is imported with cross-dataset reuse `UNKNOWN`
- **THEN** the entry's status is `INVALIDATED` at the new memory revision
- **AND** it is not used when rows of another dataset are looked up
- **AND** a lookup with `--revision` set to the bundle's revision gives byte-identical output to before

### Requirement: Invalidation is append-only
An invalidation SHALL leave the entry, its assessments and decisions unchanged, and reads at revisions before the invalidating revision SHALL be unaffected.

#### Scenario: Historical reads after an invalidation
- **GIVEN** an entry invalidated at revision 4
- **WHEN** a lookup runs with `--revision 3`
- **THEN** its output is byte-identical to a lookup at revision 3 captured before the snapshot was registered

#### Scenario: Bundle imported before a snapshot that quarantines the row
- **GIVEN** a bundle record imported while its snapshot was absent, whose assessment lacks `QUARANTINED_SOURCE`
- **WHEN** the snapshot is imported and its row is quarantined
- **THEN** the entry's status is `INVALIDATED`

#### Scenario: Agreeing bundle evidence is kept
- **GIVEN** a bundle exported from a workspace holding snapshot S and imported into a workspace without S
- **WHEN** S is imported with the same rights
- **THEN** no memory revision is appended and every entry keeps its status

#### Scenario: Snapshot registered first
- **GIVEN** snapshot S registered with cross-dataset reuse `UNKNOWN`
- **WHEN** a bundle record for S claiming `PERMITTED` and `ANY_DATASET` is imported
- **THEN** the import is rejected with exit code 3

### Requirement: Trusted local bundle assumption
The application SHALL treat a bundle as a local file supplied by the workspace owner. The trailer digest SHALL be described as detecting corruption only, not as proof of authenticity or authorization. Every import summary and the documentation SHALL state this.

#### Scenario: Notice on import
- **WHEN** a bundle is imported
- **THEN** the summary states that the digest checks integrity only and that rights claimed by records without a local snapshot are trusted as supplied

### Requirement: Import keeps or narrows permissions
Imported evidence SHALL keep its bundled reuse scope, or the narrower scope given by `--narrow-scope dataset:<id>`, which omits entries that do not permit that dataset. Evidence already present SHALL keep its stored scope. Import SHALL never broaden any scope.

#### Scenario: Restricted entry stays restricted
- **GIVEN** a bundle entry with scope `DATASET:a`
- **WHEN** it is imported into a workspace that holds only dataset `b`
- **THEN** the entry is stored with scope `DATASET:a`
- **AND** it is not used when rows of `b` are looked up

### Requirement: Imported provenance and statuses
Imported evidence SHALL keep its evidence ID, origin, provenance, quality state, flags and decision history, and record the bundle digest it came from. Its source snapshot need not exist in the importing workspace. A bundled entry that already exists locally with identical content SHALL be skipped without changing its local status or decisions, and an entry whose ID exists with different content SHALL reject the import.

#### Scenario: Rejected status travels
- **GIVEN** a bundle with one rejected entry
- **WHEN** it is imported into an empty workspace
- **THEN** the entry is stored with status `REJECTED` and its bundled history

#### Scenario: Local decisions win for existing evidence
- **GIVEN** a workspace where evidence E is active, and a bundle where E is rejected
- **WHEN** the bundle is imported
- **THEN** E stays active
- **AND** the summary reports one entry skipped with a differing status

### Requirement: Idempotent round trip
Importing the same bundle twice SHALL leave the workspace as after the first import and report every entry as already present. Exporting a workspace, importing the bundle into an empty workspace and exporting that workspace SHALL produce a byte-identical bundle.

#### Scenario: Round trip
- **GIVEN** memory built from two synthetic datasets with flags, a rejection and narrowed scopes
- **WHEN** it is exported, imported into an empty workspace and exported again
- **THEN** the two bundles are byte-identical

#### Scenario: Round trip preserves keys and lookup decisions
- **GIVEN** workspaces W1 and W2 holding the same explicit-tree and flat-path snapshots and the same evidence policies, with memory built only in W1
- **WHEN** W1's memory is exported and imported into W2
- **THEN** every evidence entry has the same context keys in both workspaces
- **AND** `memory lookup --jsonl` gives identical per-row results in both, apart from the revision number

#### Scenario: Repeated import
- **GIVEN** a bundle imported once
- **WHEN** it is imported again
- **THEN** no evidence or revision is added
- **AND** the process exits with code 0
