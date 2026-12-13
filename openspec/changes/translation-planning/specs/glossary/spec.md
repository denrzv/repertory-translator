# Spec Delta

## ADDED Requirements

### Requirement: Glossary change preview
`repertory glossary approve --preview` and `repertory glossary retire --preview` SHALL write nothing, take no lock and leave the workspace byte-for-byte unchanged. They SHALL accept `--all-scopes` and either `--json` or `--jsonl`. They SHALL report the glossary version the change would create.

#### Scenario: Preview leaves the glossary unchanged
- **GIVEN** a workspace at glossary version 2
- **WHEN** the user runs `repertory glossary approve --source-language en --target-language ru --source-term "stitching pain" --target-term "колющая боль" --preview`
- **THEN** the report states that version 3 would be created
- **AND** `repertory glossary list` still reports version 2
- **AND** the workspace database is byte-for-byte unchanged

### Requirement: Rows affected by a glossary change
A preview SHALL evaluate each published snapshot whose source language and dataset the entry applies to, in its default working scope or in all scopes with `--all-scopes`. It SHALL count the rows where the entry would start or stop applying under `gloss-apply-v1`, by label state. With `--jsonl` it SHALL print one object per affected row, with the snapshot reference, row key, native ID and label state.

#### Scenario: Approval affects gaps and supplied rows
- **GIVEN** a snapshot with gap rows `stitching pain` and `stitching pain, night` and a labeled row `stitching pain, morning`
- **WHEN** the approval of `stitching pain` is previewed
- **THEN** the report shows 2 affected gaps and 1 affected supplied row
- **AND** states that supplied labels are not changed by a glossary entry

#### Scenario: Dataset-scoped entry
- **GIVEN** published snapshots of datasets `a` and `b`, both `en`
- **WHEN** the approval of an entry with `--dataset a` is previewed
- **THEN** only rows of dataset `a` are reported

#### Scenario: Retirement affects rows where the entry applies
- **GIVEN** an active entry that applies to three rows
- **WHEN** `repertory glossary retire --entry <id> --reason "test" --preview` runs
- **THEN** the report shows those three rows as affected

### Requirement: Stored plans affected by a glossary change
A preview SHALL list each published plan with an item whose applicable entries would differ after the change, with the plan ID, its pinned glossary version and the number of affected items. Stored plans SHALL stay unchanged.

#### Scenario: Plan with an affected item
- **GIVEN** a stored plan with a gap item `stitching pain` that has no applicable entry
- **WHEN** the approval of `stitching pain` is previewed
- **THEN** the report lists that plan with 1 affected item
- **AND** `plan show` for that plan is unchanged

### Requirement: Preview refuses what the change would refuse
A preview of an approval or retirement that would be refused SHALL fail with the same diagnostic and exit code as the change itself, and write nothing. Examples are a duplicate active entry and an unknown or already retired entry.

#### Scenario: Preview of a duplicate approval
- **GIVEN** an active entry for `stitching pain` in the same language pair and context
- **WHEN** the approval of another target term for it is previewed
- **THEN** stderr states that an active entry exists and must be retired first
- **AND** the process exits with code 2
