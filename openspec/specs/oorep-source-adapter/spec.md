# oorep-source-adapter Specification

## Purpose

Imports one OOREP repertory from the OOREP SQLite projection as a flat-path snapshot. It never modifies or executes the source, and it keeps every rubric, native ID, remedy link and reference exactly as the source holds them.

## Requirements

### Requirement: Read-only source handling
The `oorep` adapter SHALL handle its input exactly as the `synthesis-source-adapter` requirements "Source never opened in place", "Sidecar files rechecked", "Symbolic links resolved once" and "Stable and consistent source" describe. It SHALL never execute SQL taken from the source.

#### Scenario: Pending write-ahead log
- **GIVEN** an OOREP-shaped file with a `-wal` file beside it
- **WHEN** it is imported with `--adapter oorep --dataset publicum`
- **THEN** stderr states that the source is not a stable snapshot
- **AND** nothing is published, neither file is modified, and the process exits with code 3

#### Scenario: Private copy removed
- **WHEN** an OOREP-shaped input is imported successfully or rejected
- **THEN** no copy of it remains in the workspace afterwards

### Requirement: Allowlisted table contract
The adapter SHALL require `metadata(key text primary key, value text not null)` with `schema_version` `1`, and the rowid tables `info`, `rubric`, `rubricremedy` and `remedy` with exactly the columns and declared types of contract `oorep-schema-v1` recorded in the design. It SHALL read no other table. A missing, extra, generated or retyped column, a missing table or another schema version SHALL be a hard error naming the table and column, never a value.

#### Scenario: Unread tables ignored
- **GIVEN** a fixture that also contains FTS5 tables, materia medica tables and `sqlite_stat1`
- **WHEN** it is imported
- **THEN** the import succeeds and none of those tables is read

#### Scenario: Schema drift
- **GIVEN** a fixture whose `rubric` table has an extra column
- **WHEN** it is imported
- **THEN** stderr names the table and column, nothing is published and the process exits with code 3

### Requirement: Repertory selected by dataset ID
The dataset ID SHALL select the repertory whose `info.abbrev` equals it. Exactly one `info` row SHALL match, and its `languag` (`en` or `de`) becomes the source language. Rubrics and links of other repertories SHALL NOT be imported. A dataset ID that matches no `info` row, or more than one, SHALL be a hard error.

#### Scenario: Only the selected repertory
- **GIVEN** a fixture with repertories `publicum` (`en`) and `kent-de` (`de`)
- **WHEN** it is imported with `--dataset publicum`
- **THEN** the snapshot reference starts with `publicum:oorep:1:`, its language is `en`, and it holds only `publicum` rubrics and links

#### Scenario: Unknown repertory
- **WHEN** the fixture is imported with `--dataset boericke`
- **THEN** stderr states that the source has no repertory `boericke` and the process exits with code 3

### Requirement: Flat rubric rows
The adapter SHALL read the selected rubrics in rowid order. Each becomes one `FLAT_PATH` row in scope `ALL`, with row key `r<rowid>`, source position rowid, the typed native ID `id` (zero included), chapter ID `chapterid` and source text `fullpath` kept verbatim. It SHALL NOT split paths, create parents or deduplicate rows.

#### Scenario: Paths kept whole and repeated
- **GIVEN** two selected rubrics with the same `fullpath` containing a comma inside parentheses, and a rubric with native ID `0`
- **WHEN** they are imported
- **THEN** the snapshot holds three `FLAT` rows with their texts unchanged, and native ID `0` is kept as an integer

#### Scenario: Chapter selection in a plan
- **GIVEN** an imported fixture with rubrics in chapters `3` and `-1`
- **WHEN** the user runs `repertory plan create --dataset publicum --chapter 3`
- **THEN** only the rows of chapter `3` are planned

### Requirement: Rubric row checks
A selected rubric with a null or blank `fullpath` SHALL be a hard error naming its rowid, never its text. Repeated native IDs within the selected repertory SHALL be recorded as `DUPLICATE_NATIVE_ID` anomalies and quarantined, keeping every row.

#### Scenario: Blank path
- **GIVEN** a selected rubric whose `fullpath` is blank
- **WHEN** the fixture is imported
- **THEN** stderr names the `rubric` rowid, nothing is published and the process exits with code 3

#### Scenario: Repeated native ID
- **GIVEN** two selected rubrics with native ID `7`
- **WHEN** the fixture is imported
- **THEN** both rows are stored and quarantined with `DUPLICATE_NATIVE_ID`

### Requirement: Remedy links kept verbatim
The adapter SHALL keep every `rubricremedy` row of the selected repertory in rowid order, including identical repeated rows. Its `weight` SHALL be the grade, checked by "Grade range check". A link resolves by `rubricid` against the native IDs of the snapshot. A link that matches no rubric SHALL be recorded as a `MISSING_REFERENCE` anomaly and quarantined, never dropped.

#### Scenario: Orphan and repeated links
- **GIVEN** one link whose `rubricid` matches no rubric and two identical links of one rubric
- **WHEN** the fixture is imported
- **THEN** all three links are stored, the orphan is a quarantined `MISSING_REFERENCE` link, and both repeated links are eligible

### Requirement: Untranslatable references kept
Every `remedy` row, the selected `info` row and every `metadata` row SHALL be kept verbatim as reference records in rowid order. They SHALL never count as labels or be planned for translation.

#### Scenario: References are not labels
- **WHEN** a fixture with remedies is imported and coverage is reported
- **THEN** the remedies count as references, and coverage counts only rubric rows

### Requirement: Optional local OOREP snapshot expectations
Default verification SHALL NOT require a real OOREP file. An opt-in check SHALL import a developer-supplied local projection into a temporary workspace and compare the counts with `docs/discovery/oorep.md`. It SHALL report only counts, digests and duration, never rubric text.

#### Scenario: Default verification
- **GIVEN** no local OOREP file is configured
- **WHEN** `./mvnw verify` runs
- **THEN** the check is skipped and the build passes

#### Scenario: Opt-in check on Publicum
- **GIVEN** the developer points the check at the inspected projection
- **WHEN** it imports dataset `publicum`
- **THEN** it confirms 74,667 rows, 74,666 distinct texts, 735,566 links, 66 `MISSING_REFERENCE` links, 185 rows without links, 27 extra repeated links and 2,432 remedies
- **AND** it confirms no row anomalies, 0 supplied labels and source language `en`
