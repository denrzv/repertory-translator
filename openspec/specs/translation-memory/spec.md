# translation-memory Specification

## Purpose

Records the Russian labels supplied with imported snapshots as translation-memory evidence. Each entry keeps its origin, provenance, quality, reuse scope and status separately, so later stages reuse only trusted, permitted evidence.

## Requirements

### Requirement: Memory build command
`repertory memory build` SHALL require `--dataset` and accept `--snapshot`, `--all-scopes`, `--workspace` and `--json`. It SHALL record evidence from one published snapshot, selected as `repertory coverage` selects it, and fail with exit code 2 for an unknown or unspecified snapshot. It SHALL NOT create a missing workspace, and SHALL fail with exit code 3 when the workspace does not exist.

#### Scenario: Build from a single snapshot
- **GIVEN** a workspace with one published snapshot of the synthetic Synthesis fixture
- **WHEN** the user runs `repertory memory build --dataset synthesis-fixture --workspace ws --json`
- **THEN** stdout contains exactly one JSON document with `status` `BUILT`, the snapshot reference, the memory revision and the counts of evidence added, already present, flagged by reason, by upstream class and rows skipped
- **AND** the process exits with code 0

#### Scenario: Ambiguous snapshot
- **GIVEN** dataset `demo` with two published snapshots
- **WHEN** the user runs `repertory memory build --dataset demo` without `--snapshot`
- **THEN** stderr lists both snapshot references
- **AND** no evidence is written
- **AND** the process exits with code 2

#### Scenario: Missing workspace
- **WHEN** the user runs `repertory memory build --dataset demo --workspace missing`
- **THEN** the process exits with code 3
- **AND** no `missing` directory is created

### Requirement: Evidence from supplied labels
A build SHALL record one evidence entry for each row in the selected scope whose supplied Russian label contains a non-whitespace code point. By default the scope is the snapshot's default working scope (chapters 2–42 for Synthesis, all rows otherwise); `--all-scopes` SHALL include every scope. Rows without a supplied label SHALL be counted as skipped and recorded nowhere.

#### Scenario: Default Synthesis scope
- **GIVEN** a Synthesis fixture with supplied labels in chapter 5, chapter 1 (Personal) and chapter 43 (Old Symptoms)
- **WHEN** memory is built without `--all-scopes`
- **THEN** only the chapter 5 labels become evidence
- **AND** the build summary reports the default scope

#### Scenario: All scopes
- **GIVEN** the same fixture
- **WHEN** memory is built with `--all-scopes`
- **THEN** the labels of chapters 1, 5 and 43 become evidence, each recording its own scope

#### Scenario: Blank label skipped
- **GIVEN** a row whose supplied label is a no-break space
- **WHEN** memory is built
- **THEN** no evidence is recorded for that row
- **AND** it is counted as skipped

#### Scenario: Negative source rowids
- **GIVEN** a valid Synthesis fixture whose labeled rubric rows in chapter 5 have the rowids -9223372036854775808, -2 and -1
- **WHEN** memory is built and the snapshot is looked up with `--rows all`
- **THEN** each of those rows becomes evidence and appears in the lookup in source order

### Requirement: Evidence content and provenance
Each evidence entry SHALL record: its ID, its origin (`SUPPLIED_LABEL`), the dataset ID, snapshot reference, row key and native ID of its source row, the source and target language, the verbatim source text and supplied label, the literal upstream source tag, the ancestor source texts that define its context, its quality state, its reuse scope and the identity version (`tm-evidence-id-v1`). Stored text SHALL be byte-for-byte the imported value.

#### Scenario: Verbatim values and upstream tag
- **GIVEN** a supplied label `  Сон, беспокойный` with a leading double space and the upstream tag `7.0 parent+text`
- **WHEN** memory is built and the evidence is exported
- **THEN** the target text is `  Сон, беспокойный` unchanged
- **AND** the upstream tag is `7.0 parent+text`, recorded apart from any match tier the application computes

### Requirement: Imported evidence is never human-verified
Evidence built from supplied labels SHALL have the quality state `IMPORTED_UNVERIFIED`. No memory operation, agreement or support count SHALL set a human-verified state, and approving a glossary term SHALL NOT change the quality of any evidence.

#### Scenario: Agreement does not verify
- **GIVEN** five evidence entries that agree on one target form
- **WHEN** memory is built and inspected
- **THEN** every entry's quality state is `IMPORTED_UNVERIFIED`

### Requirement: Canonical evidence identity
An evidence ID SHALL be the lowercase hex SHA-256 of the `canon-v1` encoding of the list of TEXT values: identity version `tm-evidence-id-v1`, origin, snapshot reference, row key and verbatim target text. Build, export and import SHALL compute it by this one contract. The evidence rule version SHALL NOT be part of the identity, so a rule change never creates a second entry for the same label.

#### Scenario: Golden identity
- **GIVEN** origin `SUPPLIED_LABEL`, snapshot reference `demo:jsonl:1:` followed by 64 zeros, row key `r1` and target text `сон`
- **WHEN** its evidence ID is computed by build, by export and by import validation
- **THEN** all three give the same documented golden value

#### Scenario: Identity is sensitive to every field
- **GIVEN** the golden inputs
- **WHEN** any one field changes, including only the target's NFC form
- **THEN** the evidence ID differs

#### Scenario: Rule version does not change identity
- **GIVEN** the golden inputs
- **WHEN** the evidence is built under `tm-evidence-v1` and under another rule version
- **THEN** both builds give the same evidence ID

### Requirement: Flag assessments per rule version
Automatic flags SHALL be recorded as an assessment of an evidence entry under one evidence rule version (`tm-evidence-v1` in M2), separate from the entry and from manual decisions.

#### Scenario: Assessment recorded with its rule
- **GIVEN** a supplied label `Sleep` for the source text `Sleep`
- **WHEN** memory is built
- **THEN** the entry has one assessment under `tm-evidence-v1` with reasons `IDENTICAL_TO_SOURCE` and `NO_CYRILLIC`

#### Scenario: Missing assessment fails closed
- **GIVEN** an evidence entry that has no assessment at the revision read
- **WHEN** its status is computed
- **THEN** its status is `INVALIDATED` and it is never used, whatever its decisions

### Requirement: Decisions survive evidence rule changes
A build under an evidence rule version not yet assessed for an existing entry SHALL append an assessment of its automatic flags for that version in a new revision, and SHALL NOT create a new entry or change earlier assessments, decisions or the entry. Manual decisions SHALL apply whatever the rule version. A read at revision R SHALL use each entry's most recently recorded assessment at or before R.

#### Scenario: Rejection kept after a rule change
- **GIVEN** evidence E built under `tm-evidence-v1` and rejected with reason `wrong polarity`
- **WHEN** memory is rebuilt under a test-only rule version that flags nothing for E
- **THEN** no new evidence is added and E gains a second assessment
- **AND** E's status is still `REJECTED` and it is not `REUSABLE` for any row

#### Scenario: New rule flags existing evidence
- **GIVEN** active evidence E assessed under `tm-evidence-v1` without flags
- **WHEN** memory is rebuilt under a test-only rule version that flags E
- **THEN** lookups at the new revision treat E as `FLAGGED`
- **AND** lookups at the earlier revision still treat E as `ACTIVE`

### Requirement: Evidence identity and idempotent builds
Evidence identity SHALL follow the canonical evidence identity contract. Building the same snapshot again under the same rule version SHALL add no evidence or assessment and change no stored evidence, status or decision. A different snapshot of the same dataset SHALL add its own evidence and leave existing evidence unchanged.

#### Scenario: Repeated build
- **GIVEN** memory built from a snapshot
- **WHEN** the same build runs again
- **THEN** the summary reports zero evidence added and every entry as already present
- **AND** the stored evidence, decisions and their count are unchanged

#### Scenario: Existing entry disagrees with the built snapshot
- **GIVEN** an entry for snapshot S whose stored rights, scope, provenance, context or `tm-evidence-v1` assessment disagree with S, and that is not yet invalidated
- **WHEN** memory is built from S
- **THEN** the build invalidates the entry in its revision and counts it as invalidated
- **AND** the entry, its assessments and decisions are unchanged

#### Scenario: Second snapshot of the same dataset
- **GIVEN** memory built from snapshot A of dataset `demo`
- **WHEN** snapshot B of `demo`, with one changed label, is imported and built
- **THEN** evidence from B is added under B's reference
- **AND** evidence from A is unchanged

### Requirement: Reuse scope from snapshot rights
Each evidence entry SHALL record a reuse scope derived from its source snapshot's rights at build time: `ANY_DATASET` when cross-dataset reuse is `PERMITTED`, otherwise `DATASET:<dataset id>`. Evidence SHALL be usable only for rows of a dataset its scope permits, and only for the same source and target language.

#### Scenario: Unknown rights restrict reuse to the source dataset
- **GIVEN** a snapshot of dataset `a` imported without `--rights`
- **WHEN** memory is built from it
- **THEN** every evidence entry has the reuse scope `DATASET:a`

#### Scenario: Permitted cross-dataset reuse
- **GIVEN** a snapshot of dataset `a` imported with `--rights cross-dataset-reuse=permitted`
- **WHEN** memory is built from it
- **THEN** every evidence entry has the reuse scope `ANY_DATASET`

### Requirement: Automatic evidence flags
A build SHALL flag evidence, recording every applicable reason, when: its source row is quarantined (`QUARANTINED_SOURCE`); its normalized target equals its normalized source (`IDENTICAL_TO_SOURCE`); the target has no Cyrillic letter (`NO_CYRILLIC`); a word mixes Cyrillic and Latin letters (`MIXED_SCRIPT_WORD`); or the target has a control character or U+FFFD (`CORRUPTED_TEXT`). Flagged evidence is kept and reported.

#### Scenario: Quarantined source row
- **GIVEN** a fixture row with a supplied label and a `MISSING_PARENT` anomaly
- **WHEN** memory is built
- **THEN** its evidence is recorded with status `FLAGGED` and reason `QUARANTINED_SOURCE`
- **AND** the build summary counts it under that reason

#### Scenario: Several reasons
- **GIVEN** a supplied label `Sleep` for the source text `Sleep`
- **WHEN** memory is built
- **THEN** the evidence is flagged with both `IDENTICAL_TO_SOURCE` and `NO_CYRILLIC`

#### Scenario: Homoglyph corruption
- **GIVEN** a supplied label whose word `сон` is spelled with a Latin `o`
- **WHEN** memory is built
- **THEN** the evidence is flagged `MIXED_SCRIPT_WORD`

#### Scenario: Latin abbreviation next to Russian words
- **GIVEN** the supplied label `утром, a.m.`
- **WHEN** memory is built
- **THEN** the evidence is not flagged

### Requirement: Manual evidence decisions
`repertory memory evidence reject|flag|clear` SHALL require `--evidence <id>` and `--reason <text>`. `reject` and `flag` record a manual rejection or flag, and `clear` withdraws manual decisions; the resulting status follows the status replay rule. Each decision SHALL be appended to the evidence's history with its kind, reason, time and memory revision; no decision is deleted or rewritten.

#### Scenario: Reject and clear
- **GIVEN** an active evidence entry
- **WHEN** the user rejects it with reason `wrong polarity` and later clears it
- **THEN** its history lists both decisions in order
- **AND** its status is `REJECTED` after the first command and `ACTIVE` after the second

#### Scenario: Flag does not downgrade a rejection
- **GIVEN** a rejected evidence entry
- **WHEN** the user flags it
- **THEN** its status stays `REJECTED`
- **AND** its history lists the rejection and the flag in order

#### Scenario: Clearing does not remove automatic flags
- **GIVEN** evidence flagged `NO_CYRILLIC` and then rejected manually
- **WHEN** the user clears it
- **THEN** its status is `FLAGGED` with reason `NO_CYRILLIC`

#### Scenario: Unknown evidence
- **WHEN** the user rejects an evidence ID that does not exist
- **THEN** stderr states that the evidence is unknown
- **AND** the process exits with code 2

### Requirement: Deterministic status replay
Status SHALL be replayed in decision order: `reject` sets the manual status to `REJECTED`; `flag` raises it to `FLAGGED` but never lowers `REJECTED`; `clear` removes it. The effective status is the more severe of the manual and automatic status (`REJECTED` > `FLAGGED` > `ACTIVE`). An entry invalidated at or before the revision read, or without any assessment at that revision, SHALL have the effective status `INVALIDATED` instead, which no decision changes.

#### Scenario: Decisions do not lift an invalidation
- **GIVEN** an invalidated entry
- **WHEN** it receives `clear`
- **THEN** the decision is recorded and its status stays `INVALIDATED`

#### Scenario: Replay sequence
- **GIVEN** an active entry without automatic flags
- **WHEN** it receives `reject`, `flag`, `clear` and `flag` in that order
- **THEN** its status after each decision is `REJECTED`, `REJECTED`, `ACTIVE` and `FLAGGED`

### Requirement: Excluded evidence is never reused automatically
Evidence whose status is `FLAGGED`, `REJECTED` or `INVALIDATED` SHALL NOT contribute to a `REUSABLE` or `SUGGESTION` decision or to support counts. It SHALL be counted as excluded in lookup results and MAY appear only in hint listings marked with its status.

#### Scenario: Rejected exact-path evidence
- **GIVEN** the only exact-path evidence for a gap row is rejected
- **WHEN** the row is looked up
- **THEN** its decision is not `REUSABLE`
- **AND** the result counts one excluded evidence entry

### Requirement: Affected-row preview
Every evidence decision command SHALL accept `--preview`. With `--preview` it SHALL write nothing and report the row keys, per published snapshot the evidence may serve, whose default lookup result (gap rows of the default working scope) would change in decision, forms or dependencies. Without `--preview` the report SHALL be printed after the decision is recorded.

#### Scenario: Preview changes nothing
- **GIVEN** evidence that is the sole exact-path support for two gap rows in the fixture
- **WHEN** the user runs `repertory memory evidence reject --evidence <id> --reason test --preview --json`
- **THEN** stdout lists exactly those two row keys with their current and resulting decisions
- **AND** the workspace database is byte-for-byte unchanged

### Requirement: Memory revisions
Every successful memory build, bundle import, evidence decision and policy change SHALL append a memory revision with its kind (`BUILD`, `IMPORT`, `DECISION` or `POLICY`) and counts, and a snapshot import that invalidates evidence SHALL append one of kind `IMPORT`. Reports and exports SHALL state the revision they read. A build or import that adds evidence, assessments or invalidations SHALL publish a revision; one that adds none SHALL NOT append one.

#### Scenario: Reassessment alone publishes a revision
- **GIVEN** memory at revision 1 built under `tm-evidence-v1`
- **WHEN** the same snapshot is built under a test-only rule version, adding no evidence but new assessments
- **THEN** the build publishes revision 2 of kind `BUILD`
- **AND** a repeated build under that rule appends no revision

#### Scenario: Revision advances on change only
- **GIVEN** memory at revision 1 after a build
- **WHEN** the same build runs again and then one evidence entry is rejected
- **THEN** the repeated build reports revision 1
- **AND** the rejection creates revision 2

### Requirement: Atomic memory writes
Memory builds and bundle imports SHALL write evidence, context keys, assessments, decisions and invalidations in bounded batches under a staging revision and publish them in one final short transaction. Reads SHALL see only rows of published revisions. Recovery SHALL remove only rows owned by a staging revision, never published evidence, assessments, decisions or invalidations.

#### Scenario: Interrupted build
- **GIVEN** a build killed after its first batch was committed
- **WHEN** the user runs `repertory memory lookup`
- **THEN** none of the staged evidence is used
- **AND** the next `repertory memory build` removes the staged rows before writing

#### Scenario: Failure after publication
- **GIVEN** a build whose publishing transaction committed and which then fails while printing its summary
- **WHEN** the command ends and another mutating command runs
- **THEN** the revision is still published with all its evidence
- **AND** the process exited with code 1

#### Scenario: Interrupted reassessment
- **GIVEN** published evidence E with a `tm-evidence-v1` assessment and a rejection, and a reassessment build killed after staging a new assessment for E
- **WHEN** the next mutating command recovers the workspace
- **THEN** the staged assessment is removed
- **AND** E, its `tm-evidence-v1` assessment and its rejection are unchanged and E is still `REJECTED`

#### Scenario: Concurrent build refused
- **GIVEN** a separate process holding the workspace lock
- **WHEN** the user runs `repertory memory build`
- **THEN** the process exits with code 3, stating that the workspace is in use

### Requirement: Source data untouched
Memory and glossary commands SHALL NOT modify snapshot metadata, source rows, paths, links, anomalies or rights. Supplied labels SHALL remain the only stored supplied values; evidence references them by snapshot and row key.

#### Scenario: Snapshot content digest unchanged
- **GIVEN** a published snapshot and its content digest
- **WHEN** memory is built, evidence is rejected and a bundle is imported
- **THEN** recomputing the snapshot's content digest gives the same value
- **AND** `repertory coverage` output for the snapshot is byte-identical to before

### Requirement: Evidence policy command
`repertory memory policy set --dataset <id> --cap <class>=<none|suggestion|hint> --reason <text>` (repeatable `--cap`) SHALL take the lock and append a new policy version for the dataset with a memory revision. Classes not given keep their current caps, or the default caps when no policy exists. `repertory memory policy list` SHALL show each dataset's versions. Versions are never edited or deleted.

#### Scenario: Unspecified classes keep current caps
- **GIVEN** a policy for `mem-a` capping `MISSING` at `NONE`
- **WHEN** the user runs `repertory memory policy set --dataset mem-a --cap text=suggestion --reason test`
- **THEN** the new version caps `TEXT` at `SUGGESTION` and keeps `MISSING` at `NONE`
- **AND** `repertory memory policy list` shows both versions

#### Scenario: Invalid cap
- **WHEN** the user passes `--cap path=always`
- **THEN** stderr names the invalid cap
- **AND** the process exits with code 2

### Requirement: Policy changes need no rebuild
A policy change SHALL affect lookups at later revisions without reimporting a snapshot or rebuilding memory, and SHALL NOT change any evidence, tag, flag, decision, quality state, reuse scope or supplied label. No policy SHALL treat an upstream tag as proof of accuracy or human review.

#### Scenario: Relaxing a cap
- **GIVEN** a gap row whose only exact-path evidence is tagged `7.0 parent+text` and looked up as `SUGGESTION`
- **WHEN** the policy for its source dataset caps `PARENT_TEXT` at `NONE` and the row is looked up again
- **THEN** the decision is `REUSABLE`
- **AND** the evidence rows and their quality state are unchanged

### Requirement: Memory status report
`repertory memory status` SHALL accept `--workspace` and `--json` and report, without taking the lock or writing, the latest revision and evidence counts by origin, source dataset, reuse scope, status, flag reason and upstream class.

#### Scenario: Status after a build
- **GIVEN** memory built from the synthetic fixture
- **WHEN** the user runs `repertory memory status --json`
- **THEN** stdout contains exactly one JSON document whose counts match the build summary
- **AND** the process exits with code 0
