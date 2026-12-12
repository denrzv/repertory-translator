# jsonl-source-adapter Specification

## Purpose

Imports synthetic rubric data from a strict JSONL contract, so that explicit-parent trees and flat full-path rows can be tested deterministically without real datasets.

## Requirements

### Requirement: Strict record contract
Each line of a `jsonl` input SHALL be one JSON object with the fields of the documented record contract, under these rules:
- required: `datasetId`, `rowKey`, `rubricId`, `structure`, `sourceLanguage`, `sourceText`
- optional: `parentId`, `ordinal`, `level`, `chapterId`, `textRu`, `commentRu`, `textRuSource`, `metadata`

Any violation SHALL be a hard error that names the line and field.

#### Scenario: Missing required field
- **GIVEN** a line without `rowKey`
- **WHEN** the file is imported with `--adapter jsonl`
- **THEN** stderr names the line number and `rowKey`
- **AND** the process exits with code 3

#### Scenario: Blank line
- **GIVEN** a file whose third line is empty
- **WHEN** the file is imported
- **THEN** stderr names line 3 as not a JSON object
- **AND** the process exits with code 3

#### Scenario: Unknown field
- **GIVEN** a line that has the extra field `parentKey`
- **WHEN** the file is imported with `--adapter jsonl`
- **THEN** stderr names the line number and `parentKey`
- **AND** the process exits with code 3

#### Scenario: Duplicate key in one object
- **GIVEN** a line that contains `sourceText` twice
- **WHEN** the file is imported
- **THEN** stderr names the line number and `sourceText`
- **AND** the process exits with code 3

#### Scenario: Wrong value type
- **GIVEN** a line whose `level` is the string `"2"`
- **WHEN** the file is imported
- **THEN** stderr names the line number and `level`
- **AND** the process exits with code 3

### Requirement: Strict UTF-8 input
The input SHALL be decoded as strict UTF-8 with no byte order mark. A malformed byte sequence, a byte order mark, or a JSON escape that produces an unpaired surrogate SHALL be a hard error that names the line.

#### Scenario: Unpaired surrogate escape
- **GIVEN** a line whose `sourceText` is `"\ud800"`
- **WHEN** the file is imported
- **THEN** stderr names that line as invalid encoding
- **AND** the process exits with code 3

### Requirement: Dataset selection within a file
The import SHALL publish only the records whose `datasetId` equals `--dataset`. Every line is still parsed and validated. Records of other datasets are counted and used only to detect parent references outside the dataset scope. An input with no record for the selected dataset SHALL be rejected with exit code 3.

#### Scenario: Multi-dataset example file
- **GIVEN** the repository file `examples/rubrics.jsonl`
- **WHEN** it is imported with `--dataset synthetic-tree`
- **THEN** the snapshot contains exactly the 3 `synthetic-tree` records
- **AND** the summary reports 6 records from other datasets as not imported

#### Scenario: Dataset absent from the file
- **WHEN** `examples/rubrics.jsonl` is imported with `--dataset missing`
- **THEN** stderr states that the input has no records for dataset `missing`
- **AND** the process exits with code 3

### Requirement: Record-level rules for every dataset
Every line SHALL be checked against every record-level rule before dataset selection, including a valid `structure` value and, in a `FLAT_PATH` record, an absent or null `parentId` and `level`. Rules that compare records with each other SHALL apply within the selected dataset only.

#### Scenario: Invalid record of another dataset
- **GIVEN** a file whose first line is a valid `demo` record and whose second line is an `other` record with `structure` `FLAT_PATH` and a `parentId`
- **WHEN** it is imported with `--dataset demo`
- **THEN** stderr names line 2 and `parentId`
- **AND** nothing is published
- **AND** the process exits with code 3

#### Scenario: Other datasets may differ in structure and language
- **GIVEN** a file with one valid `EXPLICIT_PARENT` `en` record of `demo` and one valid `FLAT_PATH` `de` record of `other`
- **WHEN** it is imported with `--dataset demo`
- **THEN** the snapshot contains the one `demo` record and reports one record from other datasets

### Requirement: Consistent structure and language
All records of the selected dataset SHALL share one `structure` value, either `EXPLICIT_PARENT` or `FLAT_PATH`, and one `sourceLanguage`. These become the snapshot's structure kind and source language. Mixed values SHALL be a hard error.

#### Scenario: Mixed structures
- **GIVEN** a dataset with one `EXPLICIT_PARENT` record and one `FLAT_PATH` record
- **WHEN** it is imported
- **THEN** stderr states that the dataset mixes structure kinds
- **AND** the process exits with code 3

### Requirement: Explicit-parent records
In an `EXPLICIT_PARENT` dataset, `parentId` SHALL reference another record's `rubricId`, and `null` or an absent `parentId` marks a root. Parent resolution, levels, chapters and paths follow the `source-graph-validation` rules.

#### Scenario: Tree with supplied labels
- **GIVEN** the `synthetic-tree` records `Day` → `Weather` → `Rain`, where `Weather` has no `textRu`
- **WHEN** they are imported
- **THEN** each row keeps its own parent link, source text and supplied label
- **AND** `Rain` has a resolved path through `Day` and `Weather`

### Requirement: Flat-path records
In a `FLAT_PATH` dataset, `parentId` and `level` SHALL be null or absent, or the import fails with a hard error. `sourceText` is the complete display path, kept verbatim. The import SHALL NOT split it on punctuation or create parent rows.

#### Scenario: Flat path is not split
- **GIVEN** the `synthetic-flat` record `Tag, Wetter (Wind, Regen)`
- **WHEN** it is imported
- **THEN** the snapshot contains exactly one row, with that text and a `FLAT` path

#### Scenario: Flat record with a parent
- **GIVEN** a `FLAT_PATH` record with `parentId` `"0"`
- **WHEN** it is imported
- **THEN** stderr names the line and `parentId`
- **AND** the process exits with code 3

### Requirement: Metadata and supplied values preserved
`metadata` SHALL be stored as an equivalent JSON object, with the same keys, values and nesting. Numbers SHALL keep their exact value and scale: no rounding to binary floating point, overflow to infinity or underflow to zero. `textRu`, `commentRu` and `textRuSource` SHALL be stored verbatim as supplied values in target language `ru`, separately from the source text.

#### Scenario: Nested metadata
- **GIVEN** a record with metadata `{"origin": {"page": 12}, "tags": ["a", "b"]}`
- **WHEN** it is imported
- **THEN** the stored metadata is equal to that object

#### Scenario: Exact metadata numbers
- **GIVEN** a record with metadata `{"precise": 0.1234567890123456789, "scaled": 1.50, "huge": 1E+400, "tiny": -4.9E-400}`
- **WHEN** it is imported
- **THEN** the stored metadata holds exactly those numbers, including the trailing zero of `1.50`
