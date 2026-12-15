# Spec Delta

## ADDED Requirements

### Requirement: Run export row format and source identity
Each row written by "Minimal successful-result JSONL export" SHALL carry `format` `repertory-run-export-v1` and the source row's `nativeId` with its imported JSON type (number or string). `snapshotRef` plus `rowKey` SHALL remain the row identity, because native IDs may collide. Adding fields keeps the format; renaming, removing or redefining a field requires a new format value.

#### Scenario: Format version and typed native ID
- **GIVEN** a successful candidate for a row imported with integer native ID `7` and another for a row with string native ID `"A-7"`
- **WHEN** the run is exported
- **THEN** each row has `format` `repertory-run-export-v1`
- **AND** their `nativeId` values are the JSON number `7` and the JSON string `"A-7"` respectively

#### Scenario: Colliding native IDs stay distinct rows
- **GIVEN** two successful candidates for different row keys of one snapshot that share the native ID `7`
- **WHEN** the run is exported
- **THEN** the file has two rows with distinct `rowKey` values and the same `nativeId`

#### Scenario: Missing source row
- **GIVEN** a successful candidate whose snapshot has no source row for its row key
- **WHEN** export is attempted
- **THEN** the command exits 3 and no output file is published

### Requirement: Run export readback
An exported file SHALL read back consistently with its summary and run. Its SHA-256 SHALL equal the reported `sha256`, its line count SHALL equal `exported`, and each line SHALL parse as one object. The `(snapshotRef, rowKey, targetLanguage)` keys SHALL be unique and equal those of the run's successful candidates. Exporting an unchanged run again to a new path SHALL produce identical bytes.

#### Scenario: Readback matches the summary
- **GIVEN** a completed synthetic mock run with partial coverage
- **WHEN** it is exported with `--json` and the file is read back
- **THEN** the file's SHA-256 equals the reported `sha256` and its line count equals `exported`
- **AND** its keys are unique, match the successful plan rows and all name the run's snapshot reference

#### Scenario: Repeated export is identical
- **GIVEN** an unchanged run exported once
- **WHEN** it is exported again to a different new path
- **THEN** both files have identical bytes and the same reported `sha256`
