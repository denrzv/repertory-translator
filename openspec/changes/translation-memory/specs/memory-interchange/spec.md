# Spec Delta

## Purpose

Moves translation memory between local workspaces as a versioned, deterministic bundle that keeps provenance, rights, statuses and decision history, and whose import can only keep or narrow reuse permissions.

## ADDED Requirements

### Requirement: Bundle format
A memory bundle SHALL be UTF-8 JSONL: a header line with the format name `repertory-memory-bundle`, format version 1, the key, evidence and agreement rule versions and the record count; one line per evidence entry ordered by evidence ID; and a trailer with the record count and the SHA-256 of all preceding bytes. It SHALL contain no timestamps of the export and no workspace path.

#### Scenario: Deterministic export
- **GIVEN** an unchanged workspace
- **WHEN** it is exported twice to two new files
- **THEN** both files are byte-identical

### Requirement: Bundle record content
Each record SHALL carry the evidence ID, origin, quality state, dataset ID, snapshot reference, row key and native ID, source and target language, verbatim source text, ancestor source texts and target text, literal upstream tag and its `upstream-v1` class, reuse scope, the three rights decisions of the source snapshot, automatic flags, and the manual decision history with kinds, reasons and times. The digest of a bundle an entry was imported from SHALL stay local and not be exported.

#### Scenario: Provenance preserved
- **GIVEN** evidence rejected with reason `wrong polarity`
- **WHEN** it is exported
- **THEN** its record contains its snapshot reference, row key, upstream tag, rights and the rejection with its reason

### Requirement: Export command
`repertory memory export` SHALL require `--output <file>` and accept a repeatable `--source-dataset`, `--narrow-scope dataset:<id>`, `--workspace` and `--json`. It SHALL refuse an existing output path and any path inside the workspace with exit code 2, and SHALL write through a temporary file in the output directory that is renamed into place only when complete.

#### Scenario: Existing output refused
- **GIVEN** a file at `out.jsonl`
- **WHEN** the user exports to `out.jsonl`
- **THEN** stderr states that the output exists
- **AND** the existing file is unchanged
- **AND** the process exits with code 2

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

#### Scenario: Repeated import
- **GIVEN** a bundle imported once
- **WHEN** it is imported again
- **THEN** no evidence or revision is added
- **AND** the process exits with code 0
