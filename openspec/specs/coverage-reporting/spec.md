# coverage-reporting Specification

## Purpose

Reports how much of an imported snapshot already has supplied Russian labels. Label coverage and full-path coverage are reported separately for each scope, so that later planning can measure gaps and path gains against a stable baseline.

## Requirements

### Requirement: Snapshot selection
`repertory coverage` SHALL report on one published snapshot, chosen by `--dataset <id>` and an optional `--snapshot <reference>`. When the dataset has several snapshots and none is named, or when the dataset or snapshot is unknown, the command SHALL exit with code 2. Its diagnostic lists the available snapshot references.

#### Scenario: Ambiguous dataset selection
- **GIVEN** dataset `demo` with two published snapshots
- **WHEN** the user runs `repertory coverage --dataset demo`
- **THEN** stderr lists both snapshot references
- **AND** stdout is empty
- **AND** the process exits with code 2

#### Scenario: Single snapshot selected implicitly
- **GIVEN** dataset `demo` with one published snapshot
- **WHEN** the user runs `repertory coverage --dataset demo`
- **THEN** the report covers that snapshot
- **AND** the process exits with code 0

### Requirement: Label coverage
For each scope, the report SHALL give:
- the number of rows
- supplied labels: rows whose supplied Russian label contains at least one non-whitespace code point
- gaps: all other rows
- gap code points: the total Unicode code points of the source text of the gap rows, each row counted once

#### Scenario: Labels, gaps and code points
- **GIVEN** a snapshot with rows `Day` (label `День`), `Weather` (no label) and `Rain` (label `Дождь`)
- **WHEN** coverage is reported
- **THEN** it shows 3 rows, 2 supplied labels, 1 gap and 7 gap code points

#### Scenario: Supplementary code points counted once
- **GIVEN** a gap row whose source text is `A𝔄` (two code points, three UTF-16 units)
- **WHEN** coverage is reported
- **THEN** that row adds 2 to the gap code points

### Requirement: Full-path coverage reported separately
Each row's path completeness SHALL depend on its path kind:
- `RESOLVED`: complete when the row has a supplied label and it is a root or its parent's path is complete
- `FLAT`: complete when the row has a supplied label
- `UNRESOLVED`: never complete, and counted as an unresolved path

Completeness SHALL be evaluated in a topological order of the resolved parent links, independent of source order. Each scope reports complete paths and unresolved paths next to, not merged with, label coverage.

#### Scenario: Missing parent blocks the child's path
- **GIVEN** rows `Day` (labeled), `Weather` (no label) and `Rain` (labeled), where `Rain` is a child of `Weather`
- **WHEN** coverage is reported
- **THEN** it shows 2 supplied labels but 1 complete path

#### Scenario: Unresolved paths counted apart
- **GIVEN** a labeled row whose parent reference is ambiguous
- **WHEN** coverage is reported
- **THEN** that row counts as a supplied label and as an unresolved path
- **AND** it does not count as a complete path

#### Scenario: Translated flat paths are complete
- **GIVEN** a flat-path snapshot with the labeled row `Tag, Wetter (Wind, Regen)` and one unlabeled row
- **WHEN** coverage is reported
- **THEN** it shows 1 supplied label, 1 complete path and 0 unresolved paths

#### Scenario: Children before parents in source order
- **GIVEN** labeled rows in source order `Rain` (child of `Weather`), `Weather` (child of `Day`) and `Day` (root)
- **WHEN** coverage is reported
- **THEN** it shows 3 complete paths
- **AND** the counts equal those for the same rows in root-first order

#### Scenario: Unlabeled parent after its child in source order
- **GIVEN** rows in source order `Rain` (labeled, child of `Weather`), `Weather` (no label, child of `Day`) and `Day` (labeled root)
- **WHEN** coverage is reported
- **THEN** it shows 1 complete path, for `Day`

### Requirement: Quarantined rows reported
Each scope SHALL report the number of quarantined rows. Quarantine SHALL NOT change label, gap, complete-path or unresolved-path counts. Each row is counted in the scope of its own chapter.

#### Scenario: Quarantined rows counted apart
- **GIVEN** a labeled root and its labeled child with a `LEVEL_MISMATCH` anomaly
- **WHEN** coverage is reported
- **THEN** the scope shows 2 supplied labels, 2 complete paths and 1 quarantined row

### Requirement: Remedy-linked path coverage
For snapshots with remedy links, each scope SHALL also report the rows that have at least one resolved, eligible remedy link, and how many of those have a complete path. Links that are ambiguous, missing or quarantined SHALL NOT count. Snapshots without remedy links SHALL report these counts as not applicable.

#### Scenario: Complete path with a remedy link
- **GIVEN** a Synthesis fixture in which one complete-path row and one gap row each have a resolved, eligible remedy link
- **WHEN** coverage is reported
- **THEN** the scope shows 2 rows with remedy links and 1 complete path with remedy links

#### Scenario: Only a quarantined link
- **GIVEN** a row whose only remedy link has grade 5
- **WHEN** coverage is reported
- **THEN** that row is not counted as a row with remedy links

### Requirement: Scopes with main chapters as default
For Synthesis snapshots, the report SHALL show the main scope (chapters 2–42) first, as the default working scope. It SHALL then show every other chapter as its own scope in ascending chapter ID, with its native ID and display name, and finally the snapshot total. Other snapshots SHALL report one scope covering all rows.

#### Scenario: Old Symptoms and Personal reported separately
- **GIVEN** a Synthesis fixture with main chapters 2–3, a "Personal" chapter 1 and an "Old Symptoms" chapter 43
- **WHEN** coverage is reported
- **THEN** the scopes appear in this order: main, chapter 1 `Personal`, chapter 43 `Old Symptoms`, total
- **AND** the main counts exclude the rows of chapters 1 and 43

### Requirement: Basis stated
Every report SHALL state that it measures supplied labels as imported, and that a filled label says nothing about its accuracy or review status.

#### Scenario: Basis in JSON
- **WHEN** coverage is reported with `--json`
- **THEN** the document's `basis` field is `SUPPLIED`

### Requirement: Machine-readable and deterministic output
By default the report SHALL be human-readable text on stdout. With `--json`, stdout SHALL contain exactly one JSON document, with stable field names and scopes in report order. Reporting the same snapshot twice SHALL produce byte-identical output.

#### Scenario: Repeated JSON report
- **GIVEN** an imported fixture snapshot
- **WHEN** `repertory coverage --json` runs twice for it
- **THEN** both runs print identical bytes on stdout
- **AND** stderr is empty for both
