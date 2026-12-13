# Spec Delta

## Purpose

Turns one published snapshot and the translation memory into a reproducible, offline work list. It selects rows by intersecting filters, decides per row whether memory or a provider would fill it, and freezes the plan together with every input that determines it. It never contacts a provider.

## ADDED Requirements

### Requirement: Plan commands
`repertory plan preview` and `repertory plan create` SHALL require `--dataset` and accept `--snapshot`, the selection filters, `--mode`, `--memory-only`, `--priority`, `--rank-batch-size`, `--memory-revision`, `--glossary-version`, `--profile`, `--budget` and `--workspace`. Both SHALL compute the same plan. Only `create` SHALL write it.

#### Scenario: Preview and create agree
- **GIVEN** the synthetic Synthesis fixture with built memory
- **WHEN** the user runs `repertory plan preview --dataset synthesis-fixture --json` and then `repertory plan create` with the same options
- **THEN** both report the same plan digest, item count and estimates
- **AND** `repertory plan list` shows one plan afterwards

#### Scenario: Unknown or unpublished snapshot
- **WHEN** the user runs `repertory plan preview --dataset unknown`
- **THEN** stderr lists the available datasets or snapshots
- **AND** stdout is empty
- **AND** the process exits with code 2

### Requirement: Preview writes nothing
`repertory plan preview` SHALL take no lock, create no file and write no row. It SHALL leave the workspace database byte-for-byte unchanged.

#### Scenario: Workspace unchanged by preview
- **GIVEN** a workspace with one imported snapshot and built memory
- **WHEN** the user runs `repertory plan preview --dataset <id> --jsonl`
- **THEN** the workspace directory holds the same files with the same bytes as before
- **AND** no `workspace.lock` file is created

### Requirement: Working scope
Selection SHALL start from the rows of the snapshot's default working scope (for Synthesis, the main chapters 2–42), or from all rows when `--all-scopes` is given.

#### Scenario: Old Symptoms excluded by default
- **GIVEN** the Synthesis fixture with gaps in chapters 2, 3 and 43
- **WHEN** a plan is previewed without `--all-scopes`
- **THEN** no row of chapter 43 is selected

#### Scenario: All scopes included on request
- **WHEN** the same plan is previewed with `--all-scopes`
- **THEN** the gaps of chapter 43 are selected

### Requirement: Filters intersect
Each filter type SHALL select the union of its repeated values. The selection SHALL be the intersection of the working scope and every filter type given. The filter types are `--chapter`, `--subtree` or `--subtree-id`, `--row` or `--id`, `--term`, `--state` and `--memory-decision`. The report SHALL state the normalized filters.

#### Scenario: Chapter and term intersect
- **GIVEN** gap rows `stitching pain` in chapters 2 and 3, and `burning pain` in chapter 2
- **WHEN** a plan is previewed with `--chapter 2 --term "stitching pain"`
- **THEN** only the chapter-2 row `stitching pain` is selected

#### Scenario: Repeated values unite
- **WHEN** a plan is previewed with `--chapter 2 --chapter 3 --term "stitching pain"`
- **THEN** both `stitching pain` rows are selected

### Requirement: Subtree selection
`--subtree <row key>` and `--subtree-id <native id>` SHALL select the named row and every row below it through resolved parent links. A flat-path row's subtree SHALL be the row itself.

#### Scenario: Subtree includes the root of the subtree
- **GIVEN** rows `Sleep` (root), `restless` (child) and `night` (grandchild)
- **WHEN** a plan is previewed with `--subtree` set to the row key of `restless` and `--mode translate-all`
- **THEN** `restless` and `night` are selected, and `Sleep` is not

### Requirement: Native-ID selectors must be unambiguous
A `--id` or `--subtree-id` value SHALL match the rows whose native ID, rendered as text, equals the value. If it matches more than one row, the command SHALL exit with code 2, write nothing, and list the matching row keys on stderr. A row key selector is never ambiguous.

#### Scenario: Duplicate native ID rejected
- **GIVEN** two leaf rows with native ID `42`
- **WHEN** the user runs `repertory plan preview --dataset <id> --id 42`
- **THEN** stderr states that native ID `42` is ambiguous and lists both row keys
- **AND** stdout is empty
- **AND** the process exits with code 2

#### Scenario: Integer and text native IDs collide
- **GIVEN** a row with integer native ID `7` and another with text native ID `"7"`
- **WHEN** the user selects `--id 7`
- **THEN** the selector is rejected as ambiguous with exit code 2

#### Scenario: Row key selects one of the duplicates
- **GIVEN** the same two rows with native ID `42`
- **WHEN** the user selects `--row` with the row key of one of them
- **THEN** exactly that row is selected

### Requirement: Unknown and out-of-scope selectors rejected
The command SHALL exit with code 2 and name the offending value on stderr in these cases:
- a `--row`, `--id`, `--subtree`, `--subtree-id` or `--chapter` value that matches no row of the snapshot
- a named row or chapter outside the working scope when `--all-scopes` is not given
- a `--term` value without any word

#### Scenario: Unknown row key
- **WHEN** the user passes `--row r999999`, which is not in the snapshot
- **THEN** stderr names `r999999` as unknown
- **AND** the process exits with code 2

#### Scenario: Chapter outside the working scope
- **GIVEN** a Synthesis fixture with chapter 43 `Old Symptoms`
- **WHEN** the user passes `--chapter 43` without `--all-scopes`
- **THEN** stderr states that chapter 43 is outside the working scope and names `--all-scopes`
- **AND** the process exits with code 2

### Requirement: Term filter
Rule `term-match-v1` SHALL select a row when the words of the term occur as a contiguous sequence in the words of the row's source text. Words are split and lower-cased as in `gloss-cand-v1`.

#### Scenario: Case-insensitive word sequence
- **GIVEN** rows `Stitching pain, night`, `pain stitching` and `stitchingpain`
- **WHEN** a plan is filtered with `--term "stitching PAIN"`
- **THEN** only `Stitching pain, night` is selected

### Requirement: State and memory decision filters
`--state` SHALL accept `missing` and `supplied`, where `missing` means a gap as defined for coverage. `--memory-decision` SHALL accept `reusable`, `suggestion`, `hint`, `conflict`, `no-match` and `quarantined`, evaluated at the pinned memory revision.

#### Scenario: Only conflicting gaps
- **GIVEN** gap rows with memory decisions `CONFLICT`, `HINT` and `NO_MATCH`
- **WHEN** a plan is previewed with `--memory-decision conflict`
- **THEN** only the `CONFLICT` row is selected

### Requirement: Fill-missing default mode
Without `--mode`, or with `--mode fill-missing`, the plan SHALL schedule only selected gaps. It SHALL count selected rows with a supplied label as preserved and SHALL NOT schedule them.

#### Scenario: Only the missing parent is scheduled
- **GIVEN** a labeled root, an unlabeled parent and a labeled child
- **WHEN** a plan is previewed in the default mode
- **THEN** only the parent is scheduled
- **AND** two supplied labels are reported as preserved

### Requirement: Translate-all mode
With `--mode translate-all`, the plan SHALL also schedule selected rows that have a supplied label. Their supplied values SHALL remain unchanged and SHALL be reported as preserved originals.

#### Scenario: Supplied rows scheduled without being changed
- **GIVEN** a labeled root and an unlabeled child
- **WHEN** a plan is created with `--mode translate-all`
- **THEN** both rows are scheduled
- **AND** the stored supplied label of the root is unchanged

### Requirement: Ineligible rows are never scheduled
A selected row that is quarantined, or whose path is `UNRESOLVED`, SHALL NOT be scheduled. It SHALL be counted as excluded, by reason. Excluded and scheduled rows together with preserved rows SHALL account for every selected row.

#### Scenario: Quarantined gap excluded
- **GIVEN** a gap row quarantined with `ANCESTOR_QUARANTINED` and two eligible gap rows
- **WHEN** a plan is previewed
- **THEN** two rows are scheduled
- **AND** one row is reported as excluded with reason `ANCESTOR_QUARANTINED`

### Requirement: Memory routing
Each scheduled row SHALL be looked up at the pinned memory revision. A row whose decision is `REUSABLE` SHALL get route `MEMORY`, with its reusable form and supporting evidence IDs. Every other scheduled row SHALL get route `PROVIDER`. The plan SHALL never apply a `SUGGESTION`, `HINT` or `CONFLICT` form.

#### Scenario: Reusable and suggested gaps
- **GIVEN** a gap with decision `REUSABLE` and a gap with decision `SUGGESTION`
- **WHEN** a plan is previewed
- **THEN** the first gap's route is `MEMORY` and the second gap's route is `PROVIDER`
- **AND** each item reports its memory decision and tier

### Requirement: Memory-only plans
With `--memory-only`, rows that would get route `PROVIDER` SHALL get route `UNMATCHED` instead. The plan SHALL record that provider dispatch, remote verification and fallback are disabled. Its provider, verification and repair estimates SHALL be zero, and it SHALL report the unmatched rows by memory decision.

#### Scenario: Memory-only preview
- **GIVEN** one `REUSABLE` gap and two `NO_MATCH` gaps
- **WHEN** the user runs `repertory plan preview --dataset <id> --memory-only --json`
- **THEN** one item has route `MEMORY` and two have route `UNMATCHED`
- **AND** the estimated provider requests and costs are zero
- **AND** the report states that verification and fallback are disabled

### Requirement: Pinned memory revision and glossary version
A plan SHALL read memory at `--memory-revision <n>`, which defaults to the latest published revision, and glossary entries at `--glossary-version <n>`, which defaults to the latest version. It SHALL record both values. An unknown, staging or discarded revision, or an unknown glossary version, SHALL be rejected with exit code 2.

#### Scenario: Historical memory revision
- **GIVEN** memory revisions 1 and 2, where revision 2 rejects the evidence behind a `REUSABLE` gap
- **WHEN** a plan is previewed with `--memory-revision 1`
- **THEN** that gap's route is `MEMORY`
- **AND** with `--memory-revision 2` its route is `PROVIDER`

### Requirement: Applicable glossary entries recorded
Rule `gloss-apply-v1` SHALL apply an approved entry to a scheduled row when all of the following hold at the pinned version:
- the language pair matches
- the entry's dataset is absent or equals the row's dataset
- the entry's chapter context is absent or equals the row's root source text (case-folded `tm-key-v1`)
- the term matches the row under `term-match-v1`

Each item SHALL list its applicable entry IDs.

#### Scenario: Chapter-scoped entry
- **GIVEN** an entry `drawing` → `тянущая` limited to chapter context `Back`, and gap rows `drawing` under the roots `Back` and `Head`
- **WHEN** a plan is previewed
- **THEN** only the row under `Back` lists the entry

### Requirement: Translation units and context hashes
Each scheduled item SHALL reference a translation unit identified by `tu-id-v1`. The identity covers the language pair, the strategy, and the verbatim ancestor and source texts: `TREE_LABEL` with ancestors for `RESOLVED` rows, `FLAT_PATH` without ancestors for `FLAT` rows. Each item SHALL also carry a context hash over its unit, applicable glossary entries and memory result.

#### Scenario: Identical paths share a unit
- **GIVEN** two gap rows with distinct row keys and identical verbatim ancestor and source texts
- **WHEN** a plan is created
- **THEN** both items reference the same unit
- **AND** the report counts 2 items and 1 unit

### Requirement: Dispatch eligibility stated
Every plan SHALL report the snapshot's external-processing right. A plan with `PROVIDER` items whose snapshot's external processing is not `PERMITTED` SHALL be recorded and reported as not dispatchable, with reason `EXTERNAL_PROCESSING_NOT_PERMITTED`. Planning itself SHALL never send data externally.

#### Scenario: Unknown rights
- **GIVEN** a snapshot imported without `--rights`
- **WHEN** a plan with provider items is created
- **THEN** the plan is reported as not dispatchable with reason `EXTERNAL_PROCESSING_NOT_PERMITTED`
- **AND** the process exits with code 0

### Requirement: Reproducible plan digest
A plan SHALL have a digest (`tp-id-v1`) over its definition and its ordered items. The definition covers the snapshot, mode, memory-only flag, normalized filters, priority, batch size, memory revision, glossary version, profile digest, budget and rule versions. Identical inputs SHALL give an identical digest, item list and report.

#### Scenario: Same inputs, same plan
- **GIVEN** an unchanged workspace
- **WHEN** the same `plan preview --jsonl` runs twice
- **THEN** both outputs are byte-identical

#### Scenario: Idempotent creation
- **GIVEN** a created plan
- **WHEN** `plan create` runs again with the same options and pinned versions
- **THEN** the summary states status `ALREADY_PLANNED` with the existing plan ID
- **AND** no plan, item or unit row is added

### Requirement: Immutable stored plans
A created plan, its items and its units SHALL never be edited or deleted. Later imports, memory changes and glossary changes SHALL NOT change any stored plan.

#### Scenario: Plan unchanged by a later rejection
- **GIVEN** a stored plan with a `MEMORY` item supported by evidence E
- **WHEN** E is rejected
- **THEN** `plan show --plan <id> --jsonl` prints exactly the same bytes as before the rejection

### Requirement: Empty plans not stored
`plan create` SHALL refuse a plan with no scheduled item with exit code 3 and write nothing. `plan preview` SHALL report it with exit code 0.

#### Scenario: Selection with nothing to schedule
- **GIVEN** a selection that contains only rows with supplied labels
- **WHEN** `plan create` runs in the default mode
- **THEN** stderr states that the plan has no scheduled item
- **AND** the process exits with code 3 and no plan is stored

### Requirement: Plan report
The plan report SHALL state:
- the snapshot reference, plan digest, mode, normalized filters, pinned versions and dispatch eligibility
- selected, scheduled, preserved and excluded counts, with the excluded counts by reason
- items by route and by memory decision, and units
- applicable glossary entries with their item counts
- the path projections and estimates

It SHALL state that no provider was contacted, that estimates are not bills, and that memory decisions are not human review.

#### Scenario: Notices in text output
- **WHEN** the user runs `repertory plan preview --dataset <id>` without `--json` or `--jsonl`
- **THEN** stdout states that no provider was contacted, that estimates are not bills, and that memory decisions are not human review

### Requirement: Per-item output
With `--jsonl`, `plan preview` and `plan show` SHALL print one JSON object per item in plan order. Each object carries:
- position, round and credit
- row key, native ID, chapter ID, depth and verbatim source text
- route, memory decision and tier
- the reusable form and evidence IDs for `MEMORY` items
- applicable glossary entry IDs
- unit ID, context hash, and source and context code points
- the plan digest

#### Scenario: Items in plan order
- **WHEN** the user runs `repertory plan show --plan <id> --jsonl`
- **THEN** stdout contains one JSON object per item, ordered by position
- **AND** every object states the plan digest

### Requirement: Stored plan reports
`repertory plan list` SHALL list published plans in ascending plan ID with their digest, snapshot, mode and item count. `repertory plan show --plan <id>` SHALL reproduce the stored report and items. It SHALL also report the latest memory revision and glossary version next to the pinned ones, without recomputing items. Both commands SHALL be read-only. An unknown or unpublished plan SHALL exit with code 2.

#### Scenario: Newer memory than the plan
- **GIVEN** a plan pinned to memory revision 3, and memory now at revision 5
- **WHEN** the user runs `repertory plan show --plan <id> --json`
- **THEN** the report states pinned revision 3 and latest revision 5
- **AND** the items are those stored at creation

#### Scenario: Unknown plan
- **WHEN** the user runs `repertory plan show --plan 999`
- **THEN** stderr states that plan 999 is unknown
- **AND** the process exits with code 2

### Requirement: Source and memory untouched by planning
Planning SHALL NOT modify source files, snapshot rows, memory evidence, decisions, policies or glossary entries. The input SHA-256 and content digest of the snapshot SHALL be unchanged after `plan create`.

#### Scenario: Snapshot integrity after plan creation
- **GIVEN** an imported fixture snapshot and its input file
- **WHEN** a plan is created
- **THEN** the input file's SHA-256 and the snapshot content digest equal their values before planning
- **AND** every source, memory and glossary table has the same rows as before
