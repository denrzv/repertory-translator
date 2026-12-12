# source-graph-validation Specification

## Purpose

Defines the structural checks that every source adapter's rows pass before a snapshot is published. Input that cannot form a trustworthy tree is rejected. Recoverable anomalies are quarantined and reported without losing, repairing or merging rows.

## Requirements

### Requirement: Rejected input versus quarantined anomalies
Validation SHALL split findings into hard errors and anomalies. Hard errors reject the import with exit code 3 and publish nothing. Anomalies are stored with the snapshot and reported, while every affected row is kept. Hard errors are malformed records, invalid encoding, duplicate row keys, cycles and a path deeper than 256 rows, plus the adapter-specific errors defined by each adapter.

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
- **GIVEN** an input label `" Café  "` with a combining accent and surrounding spaces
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

### Requirement: Bounded depth
A resolved path SHALL contain at most 256 rows from the root to the row, both included. A deeper path SHALL be the hard error `DEPTH_LIMIT_EXCEEDED`, which names the row key at which the limit is exceeded. Checking it SHALL NOT depend on recursion depth.

#### Scenario: Chain deeper than the limit
- **GIVEN** an explicit-parent chain of 10,000 rows
- **WHEN** it is imported
- **THEN** stderr reports `DEPTH_LIMIT_EXCEEDED` with a row key
- **AND** the process exits with code 3 without a stack overflow

### Requirement: Order-independent processing
Validation, path derivation and eligibility SHALL process rows in a topological order of the resolved parent links. That order SHALL be derived from the links, not from source order. The same set of rows in any source order SHALL yield the same paths, eligibility and anomaly types for each row key.

#### Scenario: Children appear before their parents
- **GIVEN** rows in source order `Rain` (child of `Weather`), `Weather` (child of `Day`) and `Day` (root)
- **WHEN** the input is imported
- **THEN** `Rain` has a `RESOLVED` path through `Day` and `Weather` with depth 2
- **AND** the paths equal those from importing the same rows in root-first order

### Requirement: Level and chapter consistency
When levels are given, each row with a resolved parent SHALL have a level exactly one greater than its parent's. Otherwise it gets a `LEVEL_MISMATCH` anomaly. When chapters are given, each row SHALL share its resolved parent's chapter. Otherwise it gets a `CHAPTER_MISMATCH` anomaly. Rows with these anomalies are kept with their verbatim values. The parent link stays resolved. Depth comes from the ancestry and never from `level`. The row's scope comes from its own chapter.

#### Scenario: Level gap
- **GIVEN** a root at level 1 and its child at level 3
- **WHEN** the input is imported
- **THEN** the child is stored with level 3 and a `LEVEL_MISMATCH` anomaly
- **AND** the child's path is `RESOLVED` with depth 1

#### Scenario: Chapter boundary crossed
- **GIVEN** a root in chapter 2 and its child in chapter 3
- **WHEN** the input is imported
- **THEN** the child is stored with chapter 3 and a `CHAPTER_MISMATCH` anomaly
- **AND** the child belongs to the scope of chapter 3

### Requirement: Duplicate native identifiers kept apart
Rows that share a native ID SHALL all be kept under their distinct row keys, with a `DUPLICATE_NATIVE_ID` anomaly that lists those row keys. Each of them SHALL resolve its own parent and get its own path. Any reference by that native ID, whether as a parent or from a remedy link, SHALL be quarantined as ambiguous rather than attached to one of the rows.

#### Scenario: Two leaves with the same native ID
- **GIVEN** two leaf rows with native ID `42` under different parents
- **WHEN** the input is imported
- **THEN** both rows are stored with their own row keys, parents, labels and `RESOLVED` paths
- **AND** one `DUPLICATE_NATIVE_ID` anomaly lists both row keys

### Requirement: Derived rubric paths
Each explicit-parent row SHALL get a derived path: its ancestor row keys from the root, its depth, and a deterministic path digest over the ordered native IDs and source texts from the root to the row. A row whose own parent link or any ancestor's parent link is unresolved SHALL get an `UNRESOLVED` path, which has no digest and states the nearest reason. Flat-path rows SHALL get a `FLAT` path with no parent rows.

#### Scenario: Path of a resolved row
- **GIVEN** rows `Day` (root), `Weather` (child) and `Rain` (grandchild)
- **WHEN** the input is imported
- **THEN** the path of `Rain` lists the row keys of `Day` and `Weather` in that order, with depth 2
- **AND** importing the same rows again yields the same path digest

#### Scenario: Path below a missing parent
- **GIVEN** a row whose grandparent reference has no match
- **WHEN** the input is imported
- **THEN** the row's path is `UNRESOLVED`, with reason `MISSING_PARENT`

### Requirement: Preservation independent of eligibility
Every source record SHALL be stored verbatim whatever its anomalies. Separately, each row and each remedy link SHALL get a derived eligibility, `ELIGIBLE` or `QUARANTINED`, with the sorted set of its reasons. Quarantine SHALL NOT change, repair or remove any stored source value. Later processing SHALL treat a quarantined row or link as not eligible for automated use unless it defines an explicit override.

#### Scenario: Duplicate native ID rows are quarantined
- **GIVEN** two leaf rows with native ID `42`
- **WHEN** the input is imported
- **THEN** both rows are quarantined with `DUPLICATE_NATIVE_ID`
- **AND** their source values are unchanged

### Requirement: Row quarantine reasons
A row with a `MISSING_PARENT`, `AMBIGUOUS_PARENT`, `PARENT_OUT_OF_SCOPE`, `LEVEL_MISMATCH`, `CHAPTER_MISMATCH` or `DUPLICATE_NATIVE_ID` anomaly SHALL be quarantined with that reason. A row below a quarantined row through resolved parent links SHALL be quarantined with `ANCESTOR_QUARANTINED`. A level or chapter mismatch SHALL NOT make the path unresolved.

#### Scenario: Level mismatch quarantines the subtree but keeps the path
- **GIVEN** a root at level 1, its child at level 3 and a grandchild at level 4
- **WHEN** the input is imported
- **THEN** all three rows are stored with their verbatim levels and `RESOLVED` paths
- **AND** the child is quarantined with `LEVEL_MISMATCH` and the grandchild with `ANCESTOR_QUARANTINED`
- **AND** the root is eligible

### Requirement: Link quarantine reasons
A remedy link with a `MISSING_REFERENCE`, `AMBIGUOUS_REFERENCE` or `GRADE_OUT_OF_RANGE` anomaly SHALL be quarantined with that reason. A link's eligibility SHALL NOT depend on its rubric's, and a link's quarantine SHALL NOT change its rubric's eligibility.

#### Scenario: Out-of-range grade keeps its resolution
- **GIVEN** a remedy link with grade 5 to a rubric with a unique native ID
- **WHEN** the input is imported
- **THEN** the link is resolved to that rubric and quarantined with `GRADE_OUT_OF_RANGE`
- **AND** the rubric's own eligibility is unchanged

### Requirement: Source order preserved
Each row SHALL keep its position in the source, such as its line number or physical row order, and any ordinal the source supplies. Reports and digests SHALL use source order unless they name a different sort explicitly.

#### Scenario: Siblings keep input order
- **GIVEN** sibling rows `c`, `a` and `b` in that input order
- **WHEN** the input is imported
- **THEN** their stored source positions preserve the order `c`, `a`, `b`
