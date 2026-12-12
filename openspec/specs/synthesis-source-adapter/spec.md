# synthesis-source-adapter Specification

## Purpose

Imports a Synthesis repertory SQLite file as an explicit-parent snapshot. It never modifies the file, and it keeps every rubric, supplied Russian value, remedy link and reference exactly as the source holds them.

## Requirements

### Requirement: Source never opened in place
The `synthesis` adapter SHALL never let SQLite open the input in place. It SHALL read a read-only private copy made inside the workspace and remove that copy when the import ends. It SHALL reject the input with exit code 3, publishing and reporting nothing, when a `-wal`, `-shm` or `-journal` file sits next to it.

#### Scenario: Pending write-ahead log
- **GIVEN** a Synthesis-shaped file with a `-wal` file beside it
- **WHEN** it is imported with `--adapter synthesis`
- **THEN** stderr states that the source is not a stable snapshot
- **AND** the process exits with code 3
- **AND** neither file is modified

#### Scenario: Private copy removed
- **WHEN** a Synthesis-shaped input is imported successfully or rejected
- **THEN** no copy of it remains in the workspace afterwards

### Requirement: Sidecar files rechecked
The sidecar check SHALL run before the input digest is computed, again after it is computed, and again after the source has been read, immediately before the snapshot is published. It SHALL also run when the input is already registered, before the existing snapshot is reported.

#### Scenario: Sidecar appears during import
- **GIVEN** a Synthesis-shaped file with no sidecar files
- **WHEN** it is imported with `--adapter synthesis` and a `-wal` file is created beside it after reading finishes and before publishing
- **THEN** stderr states that the source is not a stable snapshot
- **AND** no snapshot is published and no staged rows remain
- **AND** the process exits with code 3

#### Scenario: Sidecar beside an already registered input
- **GIVEN** a Synthesis-shaped file that is already registered as a snapshot
- **AND** a `-journal` file that now sits beside it
- **WHEN** the same file is imported again with the same options
- **THEN** stderr states that the source is not a stable snapshot
- **AND** stdout is empty and the existing snapshot is unchanged
- **AND** the process exits with code 3

### Requirement: Symbolic links resolved once
The import SHALL resolve the supplied input path once to its real file, and SHALL fingerprint, copy and check sidecars only for that file. Sidecars SHALL be looked for beside the real file. A supplied path that resolves to a different file when the source is re-checked SHALL be a source change.

#### Scenario: Symbolic link to a database with a write-ahead log
- **GIVEN** a symbolic link to a Synthesis-shaped file in another directory
- **AND** a `-wal` file beside the target file, not beside the link
- **WHEN** the link is imported with `--adapter synthesis`
- **THEN** stderr states that the source is not a stable snapshot
- **AND** neither file nor the link is modified, and nothing is published
- **AND** the process exits with code 3

#### Scenario: Symbolic link to an already registered input with a write-ahead log
- **GIVEN** a Synthesis-shaped file that is already registered as a snapshot
- **AND** a symbolic link to it, and a `-wal` file that now sits beside the target file
- **WHEN** the link is imported with the same options
- **THEN** stderr states that the source is not a stable snapshot
- **AND** stdout is empty and the existing snapshot is unchanged
- **AND** the process exits with code 3

#### Scenario: Symbolic link retargeted during import
- **GIVEN** a symbolic link to an input file
- **WHEN** the link is changed to point to another file with the same bytes after reading and before publishing
- **THEN** stderr states that the source changed during import
- **AND** nothing is published and no staged rows remain
- **AND** the process exits with code 3

### Requirement: Stable and consistent source
The adapter SHALL reject the input with exit code 3, publishing nothing, when the database text encoding is not UTF-8, when the SQLite quick integrity check fails, or when the copy's digest, or the input's SHA-256 digest, size, file identity or modification time taken after reading, differs from the values taken before reading.

#### Scenario: Source changes during import
- **GIVEN** a Synthesis-shaped input whose content changes between the start and the end of reading
- **WHEN** it is imported
- **THEN** stderr states that the source changed during import
- **AND** no snapshot is published
- **AND** the process exits with code 3

### Requirement: Rubric tables contract
The adapter SHALL require these tables with exactly these columns, declared types and keys (contract version 1):
- `chapter(id integer primary key, name text, name_ru text)`
- `rubric(id int, parent_id int, chapter_id int, level int, text text, see_also text, n_remedies int, n_children int, text_ru text, comment_ru text, text_ru_source text)`, a rowid table with no declared key
- `rubric_remedy(rubric_id int, remedy_code int, grade int, author_code int, flags int)`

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

### Requirement: Reference tables contract
The adapter SHALL require these tables with exactly these columns, declared types and keys (contract version 1):
- `remedy(code integer primary key, abbreviation text, full_name text, name_source text)`
- `author(code integer primary key, tag text, name_source text)`
- `note(rubric_id int, remedy_code int, grade int, author_code int, type int, text text)`
- `rubric_image(rubric_id int, file text)`

#### Scenario: Missing reference table
- **GIVEN** a Synthesis-shaped file without a `rubric_image` table
- **WHEN** it is imported
- **THEN** stderr names `rubric_image` as missing
- **AND** the process exits with code 3

### Requirement: Schema drift rejected
Column order SHALL NOT be compared. A missing allowlisted table, a missing or extra column, a changed declared type or primary key, a generated or hidden column, or a `WITHOUT ROWID` table SHALL be schema drift: a hard error that names the table and column. Tables, views and indexes outside the allowlist SHALL never be read.

#### Scenario: Changed declared type
- **GIVEN** a Synthesis-shaped file whose `rubric.level` is declared `text`
- **WHEN** it is imported
- **THEN** stderr names `rubric.level` and its declared type as drift
- **AND** the process exits with code 3

#### Scenario: Generated column shadowing the rowid
- **GIVEN** a Synthesis-shaped file whose `rubric` table has an extra generated column named `rowid`
- **WHEN** it is imported
- **THEN** stderr names `rubric.rowid` as a generated or hidden column
- **AND** nothing is published
- **AND** the process exits with code 3

#### Scenario: Unrelated objects ignored
- **GIVEN** a valid Synthesis-shaped file that also contains the views `rubric_path`, `rubric_path_ru` and `rubric_remedy_named`, and a table outside the allowlist
- **WHEN** it is imported
- **THEN** the import succeeds without reading those objects

### Requirement: Storage classes checked
Every stored value SHALL have a storage class allowed for its column by the documented contract. Contract version 1 allows only `integer`, `text` and, for nullable columns, `null`. Any other storage class SHALL be a hard error that names the table, column and row identity, but not the value.

#### Scenario: Unexpected storage class
- **GIVEN** a Synthesis-shaped file in which one `rubric.level` value is stored as a real number
- **WHEN** it is imported
- **THEN** stderr names `rubric.level`, the storage class and the row's rowid
- **AND** the process exits with code 3

### Requirement: Rubric row identity and roots
Every `rubric` row SHALL become one source rubric. Its row key is `r<rowid>`, from the row's implicit rowid in the snapshot, and its source position is that rowid. Its native ID is the source `id`, kept as a value and never used as a key. A row whose `parent_id` is null SHALL be a root. Any non-null `parent_id`, including 0, SHALL be resolved as a native ID.

#### Scenario: Child stored before its parent
- **GIVEN** a fixture in which a rubric has a lower rowid than its parent
- **WHEN** it is imported
- **THEN** the rubric keeps its own source position
- **AND** its path is resolved through its parent

### Requirement: Rubric fields preserved verbatim
The adapter SHALL preserve `id`, `parent_id`, `chapter_id`, `level`, `text`, `n_children`, `n_remedies` and `see_also` verbatim, and SHALL NOT resolve or translate `see_also`.

#### Scenario: Row count and fields
- **GIVEN** the synthetic Synthesis fixture with a documented number of `rubric` rows
- **WHEN** it is imported
- **THEN** the snapshot contains exactly that many source rubrics
- **AND** each row's preserved fields equal the fixture values

### Requirement: Supplied Russian values preserved
The adapter SHALL store `text_ru`, `comment_ru` and `text_ru_source` unchanged and separately from the English source text, as imported values in target language `ru`. A blank or missing `text_ru` SHALL stay blank. Source tags SHALL be kept as provenance, with no claim of human review.

#### Scenario: Supplied label, comment and source tag
- **GIVEN** a fixture row with `text_ru` `Дождь`, a `comment_ru` value and `text_ru_source` `7.0 parent+text`
- **WHEN** it is imported
- **THEN** the stored supplied label, comment and source tag equal those values

#### Scenario: Whitespace-only supplied label
- **GIVEN** a fixture row whose `text_ru` is three spaces
- **WHEN** it is imported
- **THEN** the stored supplied label is three spaces
- **AND** coverage counts the row as a gap

### Requirement: Chapters and scopes
The adapter SHALL store every `chapter` record with its `name` and its supplied Russian `name_ru` verbatim, without inventing an editorial order. A missing `name_ru` SHALL stay missing. Chapter names SHALL NOT count as rubric labels in coverage. Rubrics with `chapter_id` from 2 to 42 SHALL belong to the main scope. Every other chapter SHALL be its own scope, identified by its native chapter ID. A rubric's scope SHALL come from its own `chapter_id`.

#### Scenario: Non-main chapters kept separate
- **GIVEN** a fixture with chapters 1 `Personal`, 2, 3 and 43 `Old Symptoms`
- **WHEN** it is imported
- **THEN** rubrics of chapters 2 and 3 belong to the main scope
- **AND** chapters 1 and 43 are separate scopes that keep their display names

#### Scenario: Chapter without a supplied Russian name
- **GIVEN** a fixture chapter whose `name_ru` is null
- **WHEN** it is imported
- **THEN** its stored supplied Russian name is null and its `name` is unchanged

### Requirement: Remedy links preserved without deduplication
Every `rubric_remedy` row SHALL be stored in physical order with `rubric_id`, `remedy_code`, `grade`, `author_code` and `flags` verbatim, including identical rows. Links SHALL be attached by `rubric_id` to the rubric with the matching native ID. They get an `AMBIGUOUS_REFERENCE` anomaly when several rubrics match, and a `MISSING_REFERENCE` anomaly when none does. `remedy_code` and `author_code` SHALL be stored as values without being resolved.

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
Every `remedy`, `author`, `note` and `rubric_image` record SHALL be stored verbatim as a reference record of its table, in physical order. Their references to rubrics, remedies and authors SHALL be stored as values and not resolved in M1, so a reference without a target is kept without an anomaly. Codes, abbreviations, file names and note contents SHALL never be treated as translatable labels or counted in coverage.

#### Scenario: Reference record counts
- **GIVEN** a fixture with 3 remedies, 2 authors, 2 notes and 1 image record
- **WHEN** it is imported
- **THEN** the snapshot holds exactly those reference records with their original values
- **AND** none of them appears in label or path coverage

#### Scenario: Note naming an unknown author
- **GIVEN** a fixture note whose `author_code` matches no `author` record
- **WHEN** it is imported
- **THEN** the note is stored with that author code unchanged
- **AND** the import succeeds

### Requirement: Optional local snapshot expectations
Default verification SHALL NOT require a real Synthesis file. An opt-in check SHALL import a real local snapshot, given explicitly by the developer, into a temporary workspace. It SHALL compare the counts with the expectations in `docs/discovery/synthesis.md` and with the verified schema facts in the design. It SHALL report only counts, digests, duration and peak heap, never label text.

#### Scenario: Default verification
- **GIVEN** no local snapshot is configured
- **WHEN** `./mvnw verify` runs
- **THEN** the real-snapshot check is skipped and the build passes

#### Scenario: Opt-in check on the inspected snapshot
- **GIVEN** the developer points the opt-in check at the inspected local Synthesis file
- **WHEN** the check runs
- **THEN** it confirms 248,583 rows, 182,355 supplied labels, 66,228 gaps and 1,787,993 remedy links
- **AND** it confirms 179,041 rows and 97,989 complete paths in main chapters 2–42
- **AND** it confirms 43 chapters, 2,375 remedies, 956 authors, 778,351 notes and 346 images
- **AND** it confirms one `DUPLICATE_NATIVE_ID` anomaly over two rows, one `AMBIGUOUS_REFERENCE` link, and no parent, level or chapter anomalies
