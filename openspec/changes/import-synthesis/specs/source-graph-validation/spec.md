# Spec Delta

## Purpose

Defines the structural checks that every source adapter's rows pass before a snapshot is published. Input that cannot form a trustworthy tree is rejected. Recoverable anomalies are quarantined and reported without losing or merging rows.

## ADDED Requirements

### Requirement: Rejected input versus quarantined anomalies
Validation SHALL split findings into hard errors and anomalies. Hard errors reject the import with exit code 3 and publish nothing. Anomalies are stored with the snapshot and reported, while every affected row is kept. Hard errors are malformed records, invalid encoding, duplicate row keys and cycles, plus the adapter-specific errors defined by each adapter.

#### Scenario: Anomalies do not block the import
- **GIVEN** a valid input whose only findings are anomalies
- **WHEN** it is imported
- **THEN** the snapshot is published with every input row
- **AND** the summary reports the anomaly counts by type
- **AND** the process exits with code 0

### Requirement: Diagnostics without label text
Validation diagnostics SHALL identify records by row key, input line number or native ID, and SHALL NOT include source text, supplied translations or comments.

#### Scenario: Error message for a record with a label
- **GIVEN** an input in which the record at line 7 has invalid encoding and the label `Stitching`
- **WHEN** it is imported
- **THEN** stderr names line 7
- **AND** stderr does not contain `Stitching`

### Requirement: Unique row keys
Every row SHALL have a row key that is unique within its snapshot. A duplicated row key SHALL be a hard error that names the key and the positions of its occurrences.

#### Scenario: Duplicate row key
- **GIVEN** an input in which two records have the row key `b`
- **WHEN** it is imported
- **THEN** stderr names row key `b` and both positions
- **AND** the process exits with code 3

### Requirement: Well-formed Unicode preserved verbatim
Every text value SHALL be well-formed UTF-8 without unpaired surrogates, or the import fails with a hard error. Valid text SHALL be stored with its original code points: no normalization, trimming, case change or whitespace collapsing.

#### Scenario: Invalid UTF-8 byte sequence
- **GIVEN** an input with a byte sequence that is not valid UTF-8 in one label
- **WHEN** it is imported
- **THEN** stderr identifies the affected record
- **AND** the process exits with code 3

#### Scenario: Decomposed and padded text kept as is
- **GIVEN** an input label `" Café  "` with a combining accent and surrounding spaces
- **WHEN** it is imported
- **THEN** the stored label has the same code point sequence as the input

### Requirement: Parent resolution within the dataset scope
For explicit-parent input, a parent reference SHALL be resolved by native ID among the rows of the same snapshot only. The result is one of:
- one match: resolved
- no match: a `MISSING_PARENT` anomaly
- several matches: an `AMBIGUOUS_PARENT` anomaly, with no candidate chosen
- a match only in another dataset of the same input: a `PARENT_OUT_OF_SCOPE` anomaly

#### Scenario: Parent present in another dataset only
- **GIVEN** a JSONL input in which dataset `a` has a row whose parent ID exists only in dataset `b`
- **WHEN** dataset `a` is imported
- **THEN** the row is stored with a `PARENT_OUT_OF_SCOPE` anomaly
- **AND** the row has no resolved parent

#### Scenario: Parent ID shared by two rows
- **GIVEN** two rows with native ID `7` and a third row whose parent ID is `7`
- **WHEN** the input is imported
- **THEN** all three rows are stored
- **AND** the third row has an `AMBIGUOUS_PARENT` anomaly that lists both candidate row keys
- **AND** neither candidate is recorded as its parent

### Requirement: Acyclic hierarchy
The resolved parent links SHALL form no cycle, including a row that is its own parent. A cycle SHALL be a hard error that lists the row keys in the cycle.

#### Scenario: Two-node cycle
- **GIVEN** row `x` whose parent is `y` and row `y` whose parent is `x`
- **WHEN** the input is imported
- **THEN** stderr lists row keys `x` and `y` as a cycle
- **AND** the process exits with code 3

### Requirement: Level and chapter consistency
When levels are given, each row with a resolved parent SHALL have a level exactly one greater than its parent's. Otherwise it gets a `LEVEL_MISMATCH` anomaly. When chapters are given, each row SHALL share its resolved parent's chapter. Otherwise it gets a `CHAPTER_MISMATCH` anomaly. Rows with these anomalies are kept with their verbatim values.

#### Scenario: Level gap
- **GIVEN** a root at level 1 and its child at level 3
- **WHEN** the input is imported
- **THEN** the child is stored with level 3 and a `LEVEL_MISMATCH` anomaly

### Requirement: Duplicate native identifiers kept apart
Rows that share a native ID SHALL all be kept under their distinct row keys, with a `DUPLICATE_NATIVE_ID` anomaly that lists those row keys. Any reference by that native ID SHALL be quarantined as ambiguous rather than attached to one of the rows.

#### Scenario: Two leaves with the same native ID
- **GIVEN** two leaf rows with native ID `42` under different parents
- **WHEN** the input is imported
- **THEN** both rows are stored with their own row keys, parents and labels
- **AND** one `DUPLICATE_NATIVE_ID` anomaly lists both row keys

### Requirement: Derived rubric paths
Each explicit-parent row SHALL get a derived path: its ancestor row keys from the root, its depth, and a deterministic path digest over the ordered native IDs and source texts from the root to the row. A row whose ancestry includes an unresolved parent link SHALL get an `UNRESOLVED` path, which has no digest and states the reason. Flat-path rows SHALL get a `FLAT` path with no parent rows.

#### Scenario: Path of a resolved row
- **GIVEN** rows `Day` (root), `Weather` (child) and `Rain` (grandchild)
- **WHEN** the input is imported
- **THEN** the path of `Rain` lists the row keys of `Day` and `Weather` in that order, with depth 2
- **AND** importing the same rows again yields the same path digest

#### Scenario: Path below a missing parent
- **GIVEN** a row whose grandparent reference has no match
- **WHEN** the input is imported
- **THEN** the row's path is `UNRESOLVED`, with reason `MISSING_PARENT`

### Requirement: Source order preserved
Each row SHALL keep its position in the source, such as its line number or physical row order, and any ordinal the source supplies. Reports and digests SHALL use source order unless they name a different sort explicitly.

#### Scenario: Siblings keep input order
- **GIVEN** sibling rows `c`, `a` and `b` in that input order
- **WHEN** the input is imported
- **THEN** their stored source positions preserve the order `c`, `a`, `b`
