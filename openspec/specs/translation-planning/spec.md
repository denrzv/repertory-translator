# translation-planning Specification

## Purpose

Turns one published snapshot and the translation memory into a reproducible, offline work list. It selects rows by intersecting filters, decides per row whether memory or a provider would fill it, and freezes the plan together with every input that determines it. It never contacts a provider.

## Requirements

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
With `--memory-only`, rows that would get route `PROVIDER` SHALL get route `UNMATCHED` instead. The plan SHALL record that provider dispatch, remote verification and fallback are disabled. Its translation, verification and repair cost lines SHALL be `ZERO_NO_OPERATIONS`, and it SHALL report the unmatched rows by memory decision. `UNMATCHED` items SHALL never be treated as filled in its projected outcome.

#### Scenario: Memory-only preview
- **GIVEN** one `REUSABLE` gap and two `NO_MATCH` gaps
- **WHEN** the user runs `repertory plan preview --dataset <id> --memory-only --json`
- **THEN** one item has route `MEMORY` and two have route `UNMATCHED`
- **AND** the estimated provider requests are 0 and every cost line is `ZERO_NO_OPERATIONS`
- **AND** the report states that verification and fallback are disabled
- **AND** the projection `AFTER_PLAN` equals `AFTER_MEMORY`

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
Each scheduled item SHALL reference a translation unit identified by `tu-id-v1`. The identity covers the language pair, the strategy, and the verbatim ancestor and source texts: `TREE_LABEL` with ancestors for `RESOLVED` rows, `FLAT_PATH` without ancestors for `FLAT` rows. It SHALL NOT cover glossary entries or memory hints. Each item SHALL also carry a context hash over its unit, effective input, applicable glossary entries, memory result and eligibility values.

#### Scenario: Identical paths share a unit
- **GIVEN** two gap rows with distinct row keys and identical verbatim ancestor and source texts
- **WHEN** a plan is created
- **THEN** both items reference the same unit
- **AND** the report counts 2 items and 1 unit

### Requirement: Transmitted memory hints
Rule `tm-hint-v1` SHALL select the hints an item's provider input would carry: for a `SUGGESTION` or `HINT` decision, the transmittable target forms of the item's lookup result in lookup order, at most 3. Only the form text SHALL be transmitted. `CONFLICT`, `NO_MATCH` and `REUSABLE` items SHALL transmit no hints.

#### Scenario: Hint from permitted evidence transmitted
- **GIVEN** the same gap with a second `HINT` form supported only by evidence whose external processing is `PERMITTED`
- **WHEN** a plan is previewed
- **THEN** the item transmits that form only

### Requirement: Hints restricted by external-processing rights
A form SHALL be transmittable only when every supporting evidence entry of that form permits external processing, where evidence from the target snapshot follows the estimation hypothesis. Excluded forms SHALL be counted per item with reason `HINT_EXCLUDED_BY_RIGHTS`. The evidence, its decision and the item's route SHALL stay unchanged. Cross-dataset reuse permission SHALL NOT count as external-processing permission.

#### Scenario: Cross-dataset reuse is not external processing
- **GIVEN** a gap in dataset `a` whose `HINT` form is supported only by evidence from a snapshot of dataset `b` with cross-dataset reuse `PERMITTED` and external processing `DENIED`
- **WHEN** a plan is previewed
- **THEN** the item's memory decision is `HINT` and its route is `PROVIDER`
- **AND** the item transmits no hint and counts 1 hint excluded by rights
- **AND** `memory lookup` for that row still lists the form

### Requirement: Effective input identity
Each scheduled item SHALL carry an effective-input identity (`tp-input-v1`) over its unit ID, its transmitted glossary entries (entry ID, source term and target term, sorted by entry ID) and its transmitted hint texts in order. Estimation and deduplication SHALL use the effective input, never the unit alone. The effective-input identity SHALL NOT be used as a request-cache key; M3 SHALL define no request cache.

#### Scenario: Same unit, different glossary version
- **GIVEN** a gap `stitching pain`, and plans pinned to glossary version 1 (no entry) and version 2 (an applicable entry `stitching pain` → `колющая боль`)
- **WHEN** both plans are previewed
- **THEN** the item has the same unit ID in both
- **AND** its effective-input IDs differ

#### Scenario: Shared effective input estimated once
- **GIVEN** two gap rows with identical verbatim ancestor and source texts, the same applicable entries and no hints
- **WHEN** a plan is previewed
- **THEN** both items have the same effective-input ID
- **AND** the estimate counts 1 effective input

### Requirement: Dispatch eligibility stated
Rule `tp-elig-v1` SHALL give each item a value for each operation:
- local apply, for `MEMORY` items: always `ELIGIBLE`
- remote translation, for `PROVIDER` items: `ELIGIBLE` when the target snapshot permits external processing, else `BLOCKED:EXTERNAL_PROCESSING_NOT_PERMITTED`
- remote verification, for `PROVIDER` and `MEMORY` items (next requirement)

Other operations SHALL be `NOT_APPLICABLE`. Planning SHALL never send data externally.

#### Scenario: Unknown rights
- **GIVEN** a snapshot imported without `--rights`
- **WHEN** a plan with provider items is created
- **THEN** the plan is reported as not dispatchable with reason `EXTERNAL_PROCESSING_NOT_PERMITTED`
- **AND** every `PROVIDER` item's remote translation is `BLOCKED:EXTERNAL_PROCESSING_NOT_PERMITTED`
- **AND** the process exits with code 0

### Requirement: Remote verification eligibility
Remote verification SHALL be `BLOCKED:REMOTE_VERIFICATION_DISABLED` in memory-only plans and `BLOCKED:EXTERNAL_PROCESSING_NOT_PERMITTED` when the target snapshot does not permit external processing. A `MEMORY` item SHALL be `BLOCKED:EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED` when any supporting evidence entry of its reused form does not permit external processing. Otherwise it SHALL be `ELIGIBLE`.

#### Scenario: Memory item with non-transmittable evidence
- **GIVEN** a snapshot imported with `--rights external-processing=permitted`, and a `REUSABLE` gap whose evidence comes only from another snapshot of the same dataset with external processing `UNKNOWN`
- **WHEN** a plan is previewed
- **THEN** the item's local apply is `ELIGIBLE`
- **AND** its remote verification is `BLOCKED:EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED`

### Requirement: Rights checked per transmitted source
The right of every text that would be transmitted SHALL be checked against its own source: the target snapshot for source and ancestor texts, and the recorded right of each evidence entry for hint and reused forms. Cross-dataset reuse permission SHALL NOT count as external-processing permission.

#### Scenario: Permitted snapshot, restricted evidence
- **GIVEN** a snapshot that permits external processing and a `HINT` gap whose only form comes from evidence of another snapshot with external processing `DENIED`
- **WHEN** a plan is previewed
- **THEN** the item's remote translation is `ELIGIBLE`
- **AND** its effective input contains no hint

### Requirement: Plan-level dispatchability
A plan SHALL be dispatchable only when it has `PROVIDER` items and all of them are `ELIGIBLE` for remote translation. Otherwise it SHALL record the reason `NO_PROVIDER_ITEMS` or `EXTERNAL_PROCESSING_NOT_PERMITTED`.

#### Scenario: Memory-only plan
- **WHEN** a memory-only plan is previewed
- **THEN** it is not dispatchable with reason `NO_PROVIDER_ITEMS`
- **AND** every `MEMORY` item's remote verification is `BLOCKED:REMOTE_VERIFICATION_DISABLED`

### Requirement: Eligibility is not authorization
Eligibility SHALL be a statement over the plan's pinned inputs only. A stored plan SHALL NOT authorize any later dispatch. The report SHALL state `PLANNING_TIME_ELIGIBILITY_ONLY` and that a later executor must revalidate the current rights, evidence statuses and glossary entries, and recompute the effective inputs and context hashes, before sending anything.

#### Scenario: Historical plan states its limits
- **GIVEN** a stored plan whose snapshot permits external processing
- **WHEN** the user runs `repertory plan show --plan <id> --json`
- **THEN** the eligibility object states `PLANNING_TIME_ELIGIBILITY_ONLY`

### Requirement: Reproducible plan digest
A plan SHALL have a digest (`tp-id-v1`) over its definition and its ordered items. The definition covers the snapshot, its three pinned rights decisions, the language pair, mode, memory-only flag, normalized filters, priority, batch size, memory revision, glossary version, profile digest, budget and rule versions. Identical inputs SHALL give an identical digest, item list and report.

#### Scenario: Same inputs, same plan
- **GIVEN** an unchanged workspace
- **WHEN** the same `plan preview --jsonl` runs twice
- **THEN** both outputs are byte-identical

#### Scenario: Rights in the identity
- **GIVEN** a snapshot imported with `--rights external-processing=permitted`
- **WHEN** a plan is previewed with `--json`
- **THEN** the canonical definition lists external processing `PERMITTED`, cross-dataset reuse `UNKNOWN` and redistribution `UNKNOWN`
- **AND** every item's remote translation eligibility is part of the digested item list

#### Scenario: Idempotent creation
- **GIVEN** a created plan
- **WHEN** `plan create` runs again with the same options and pinned versions
- **THEN** the summary states status `ALREADY_PLANNED` with the existing plan ID
- **AND** no plan, item or unit row is added

### Requirement: Digested plan items
Each item SHALL contribute to the digest its row key, route, unit ID, effective-input ID, remote translation and verification eligibility, context hash, round and credit, in plan order.

#### Scenario: Changed hint changes the digest
- **GIVEN** two workspaces that differ only in the external-processing right of the evidence behind one item's hint
- **WHEN** the same plan is previewed in each
- **THEN** that item's effective-input IDs differ
- **AND** the plan digests differ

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
- applicable glossary entries with their item counts, distinct effective inputs and hints excluded by rights
- the path projection stages with their basis, and the estimates
- item counts per eligibility operation and value

#### Scenario: Counts reconcile
- **WHEN** a plan is previewed with `--json`
- **THEN** selected equals scheduled plus preserved plus excluded
- **AND** the items by route add up to the scheduled count

### Requirement: Plan report notices
The plan report SHALL state that no provider was contacted, that estimates are not bills or billing bounds, that eligibility is planning-time only, and that memory decisions are not human review.

#### Scenario: Notices in text output
- **WHEN** the user runs `repertory plan preview --dataset <id>` without `--json` or `--jsonl`
- **THEN** stdout states that no provider was contacted, that estimates are not bills or billing bounds, that eligibility is planning-time only, and that memory decisions are not human review

### Requirement: Per-item output
With `--jsonl`, `plan preview` and `plan show` SHALL print one JSON object per item in plan order, each stating the plan digest.

#### Scenario: Items in plan order
- **WHEN** the user runs `repertory plan show --plan <id> --jsonl`
- **THEN** stdout contains one JSON object per item, ordered by position
- **AND** every object states the plan digest

### Requirement: Per-item fields
Each per-item object SHALL carry:
- position, round, credit, row key, native ID, chapter ID, depth and verbatim source text
- route, memory decision and tier, and for `MEMORY` items the reusable form and evidence IDs
- applicable glossary entry IDs, transmitted hint count and hints excluded by rights
- unit ID, effective-input ID, context hash, and source, context, glossary and hint code points
- local apply, remote translation and remote verification eligibility

#### Scenario: Effective input in the item
- **WHEN** the user runs `repertory plan preview --dataset <id> --jsonl`
- **THEN** every object states its unit ID, effective-input ID and the three eligibility values

### Requirement: Stored plan reports
`repertory plan list` SHALL list published plans in ascending plan ID with their digest, snapshot, mode and item count. `repertory plan show --plan <id>` SHALL reproduce the stored report and items without recomputing them, and add a separate, live `currentVersions` section with the latest memory revision and glossary version. That section SHALL NOT be stored or digested. Both commands SHALL be read-only. An unknown or unpublished plan SHALL exit with code 2.

#### Scenario: Newer memory than the plan
- **GIVEN** a plan pinned to memory revision 3, and memory now at revision 5
- **WHEN** the user runs `repertory plan show --plan <id> --json`
- **THEN** the `currentVersions` section states pinned revision 3 and latest revision 5
- **AND** the items are those stored at creation
- **AND** the `plan` member is byte-identical to its value before revisions 4 and 5 were published

#### Scenario: Unknown plan
- **WHEN** the user runs `repertory plan show --plan 999`
- **THEN** stderr states that plan 999 is unknown
- **AND** the process exits with code 2

### Requirement: Byte-identical stored output
The stored report SHALL contain no live or volatile value. Under the same application release, for one plan, whatever later changes the workspace:
- `plan show --jsonl` output, the `plan` member of `plan show --json`, and every text section except current versions SHALL be byte-identical on every invocation
- `plan preview --jsonl` with the plan's inputs SHALL print the same bytes as `plan show --jsonl`

Rendering changes SHALL use a new report format version; stored reports are never rewritten.

#### Scenario: Preview output equals stored output
- **GIVEN** a plan created from a preview's inputs, with no change to the workspace since
- **WHEN** the user runs `plan preview --jsonl` with the same inputs and `plan show --plan <id> --jsonl`
- **THEN** both outputs are byte-identical

### Requirement: Translation scope limited to labels
Plans SHALL schedule only rubric and symptom labels, the rows of the snapshot. Remedy names, remedy abbreviations, native identifiers, grades and rubric-remedy relationships SHALL never become plan items, translation units or effective-input content, and SHALL remain unchanged. Remedy links SHALL only be counted for the remedy-linked path projection.

#### Scenario: Remedy data outside the plan
- **GIVEN** a Synthesis fixture whose gap rows have remedy links with abbreviations and grades
- **WHEN** a plan is created and shown with `--jsonl`
- **THEN** no item, unit or effective input contains a remedy name, abbreviation or grade
- **AND** the remedy and rubric-remedy link tables have the same rows as before

### Requirement: Source and memory untouched by planning
Planning SHALL NOT modify source files, snapshot rows, memory evidence, decisions, policies or glossary entries. The input SHA-256 and content digest of the snapshot SHALL be unchanged after `plan create`.

#### Scenario: Snapshot integrity after plan creation
- **GIVEN** an imported fixture snapshot and its input file
- **WHEN** a plan is created
- **THEN** the input file's SHA-256 and the snapshot content digest equal their values before planning
- **AND** every source, memory and glossary table has the same rows as before
