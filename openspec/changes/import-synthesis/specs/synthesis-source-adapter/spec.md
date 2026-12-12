# Spec Delta

## Purpose

Imports a Synthesis repertory SQLite file as an explicit-parent snapshot. It never modifies the file, and it keeps every rubric, supplied Russian value, remedy link and reference exactly as the source holds them.

## ADDED Requirements

### Requirement: Read-only and stable source
The `synthesis` adapter SHALL open the input read-only. It SHALL reject the input with exit code 3, publishing nothing, when:
- a `-wal` or `-journal` file sits next to it
- the database text encoding is not UTF-8
- the SQLite quick integrity check fails
- the SHA-256 digest taken after reading differs from the one taken before

#### Scenario: Pending write-ahead log
- **GIVEN** a Synthesis-shaped file with a `-wal` file beside it
- **WHEN** it is imported with `--adapter synthesis`
- **THEN** stderr states that the source is not a stable snapshot
- **AND** the process exits with code 3
- **AND** neither file is modified

#### Scenario: Source changes during import
- **GIVEN** a Synthesis-shaped input whose content changes between the start and the end of reading
- **WHEN** it is imported
- **THEN** stderr states that the source changed during import
- **AND** no snapshot is published
- **AND** the process exits with code 3

### Requirement: Allowlisted schema contract
The adapter SHALL read only the allowlisted tables `rubric`, `chapter`, `rubric_remedy`, `remedy`, `author`, `note` and `rubric_image`. Each must have exactly its contracted columns. A missing table, a missing column or an extra column in an allowlisted table SHALL be schema drift: a hard error that names the table and column. Tables outside the allowlist are never read.

#### Scenario: Missing column
- **GIVEN** a Synthesis-shaped file whose `rubric` table lacks `text_ru_source`
- **WHEN** it is imported
- **THEN** stderr names `rubric.text_ru_source` as missing
- **AND** the process exits with code 3

#### Scenario: Unexpected extra column
- **GIVEN** a Synthesis-shaped file whose `rubric_remedy` table has an extra column `weight`
- **WHEN** it is imported
- **THEN** stderr names `rubric_remedy.weight` as unexpected
- **AND** the process exits with code 3

#### Scenario: Unrelated table ignored
- **GIVEN** a valid Synthesis-shaped file that also contains a view or table outside the allowlist
- **WHEN** it is imported
- **THEN** the import succeeds without reading that object

### Requirement: Rubric rows preserved verbatim
Every `rubric` row SHALL become one source rubric. Its row key is derived from its physical row identity within the snapshot, and its native ID is the source `id` kept as a value. The adapter SHALL preserve `id`, `parent_id`, `chapter_id`, `level`, `text`, `n_children`, `n_remedies` and `see_also` verbatim, and SHALL NOT resolve or translate `see_also`.

#### Scenario: Row count and fields
- **GIVEN** the synthetic Synthesis fixture with a documented number of `rubric` rows
- **WHEN** it is imported
- **THEN** the snapshot contains exactly that many source rubrics
- **AND** each row's preserved fields equal the fixture values

### Requirement: Supplied Russian values preserved
The adapter SHALL store `text_ru`, `comment_ru` and `text_ru_source` unchanged and separately from the English source text, as imported values in target language `ru`. A blank or missing `text_ru` SHALL stay blank. Source tags SHALL be kept as provenance, with no claim of human review.

#### Scenario: Supplied label, comment and source tag
- **GIVEN** a fixture row with `text_ru` `Дождь`, a `comment_ru` value and `text_ru_source` `parent-and-text`
- **WHEN** it is imported
- **THEN** the stored supplied label, comment and source tag equal those values

#### Scenario: Whitespace-only supplied label
- **GIVEN** a fixture row whose `text_ru` is three spaces
- **WHEN** it is imported
- **THEN** the stored supplied label is three spaces
- **AND** coverage counts the row as a gap

### Requirement: Chapters and scopes
The adapter SHALL store every `chapter` record with its display names verbatim, without inventing an editorial order. Rubrics with `chapter_id` from 2 to 42 SHALL belong to the main scope. Every other chapter SHALL be its own scope, identified by its native chapter ID.

#### Scenario: Non-main chapters kept separate
- **GIVEN** a fixture with chapters 1, 2, 3 and 43
- **WHEN** it is imported
- **THEN** rubrics of chapters 2 and 3 belong to the main scope
- **AND** chapters 1 and 43 are separate scopes that keep their display names

### Requirement: Remedy links preserved without deduplication
Every `rubric_remedy` row SHALL be stored in physical order with its rubric and remedy references, grade, author code and flags verbatim, including identical pairs. Links SHALL be attached to the rubric with the matching native ID. They get an `AMBIGUOUS_REFERENCE` anomaly when several rubrics match, and a `MISSING_REFERENCE` anomaly when none does.

#### Scenario: Same pair with two grades from different authors
- **GIVEN** two `rubric_remedy` rows for the same rubric and remedy, with grades 2 and 3 and different author codes
- **WHEN** the fixture is imported
- **THEN** both links are stored with their own grade, author code and flags

#### Scenario: Link to a duplicated native ID
- **GIVEN** two rubrics with native ID `42` and a `rubric_remedy` row for rubric `42`
- **WHEN** the fixture is imported
- **THEN** the link is stored with an `AMBIGUOUS_REFERENCE` anomaly that lists both candidate row keys
- **AND** neither rubric reports the link as its own

### Requirement: Grade range check
A remedy link grade outside 1–4 SHALL be kept verbatim and reported as a `GRADE_OUT_OF_RANGE` anomaly.

#### Scenario: Grade 5
- **GIVEN** a `rubric_remedy` row with grade 5
- **WHEN** the fixture is imported
- **THEN** the link is stored with grade 5 and a `GRADE_OUT_OF_RANGE` anomaly

### Requirement: Untranslatable references kept in place
Every `remedy`, `author`, `note` and `rubric_image` record SHALL be stored verbatim as a reference record of its table, in physical order. Codes, abbreviations and note contents SHALL never be treated as translatable labels or counted in coverage.

#### Scenario: Reference record counts
- **GIVEN** a fixture with 3 remedies, 2 authors, 1 note and 1 image record
- **WHEN** it is imported
- **THEN** the snapshot holds exactly those reference records with their original values
- **AND** none of them appears in label or path coverage

### Requirement: Optional local snapshot expectations
Default verification SHALL NOT require a real Synthesis file. An opt-in check SHALL import a real local snapshot, given explicitly by the developer, into a temporary workspace and compare its counts with the expectations in `docs/discovery/synthesis.md`. It SHALL report only counts and digests, never label text.

#### Scenario: Default verification
- **GIVEN** no local snapshot is configured
- **WHEN** `./mvnw verify` runs
- **THEN** the real-snapshot check is skipped and the build passes

#### Scenario: Opt-in check on the inspected snapshot
- **GIVEN** the developer points the opt-in check at the inspected local Synthesis file
- **WHEN** the check runs
- **THEN** it confirms 248,583 rows, 182,355 supplied labels, 66,228 gaps and 1,787,993 remedy links
- **AND** it confirms 179,041 rows and 97,989 complete paths in main chapters 2–42
- **AND** it confirms one native ID shared by two rows
