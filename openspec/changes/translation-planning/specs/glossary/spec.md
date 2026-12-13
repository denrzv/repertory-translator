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
A preview SHALL evaluate only the change itself, from the latest glossary version `L` it read to the version `L+1` the change would create, never the difference between a plan's pinned version and `L`. It SHALL consider only published plans with the entry's language pair. An item is affected when:
- for approval, the entry would apply to the item's row under `gloss-apply-v1`
- for retirement, the item's stored applicable entries list the entry

#### Scenario: Retirement and plans pinned before the entry
- **GIVEN** an entry approved at version 3, a plan pinned to version 2 and a plan pinned to version 3 that lists the entry on 2 items
- **WHEN** the retirement of that entry is previewed at latest version 3
- **THEN** only the plan pinned to version 3 is listed, with 2 affected items and `versionsBehind` 0

#### Scenario: Other target language
- **GIVEN** stored plans for target language `ru`
- **WHEN** the approval of an `en` → `de` entry is previewed
- **THEN** no plan is listed

### Requirement: Affected plans reported
The preview SHALL list each plan with an affected item, with the plan ID, its pinned glossary version, `versionsBehind` (`L` minus the pinned version) and the number of affected items. It SHALL state that stored plans never change and that a change reaches a plan only through a new plan.

#### Scenario: Plan with an affected item
- **GIVEN** a stored plan with a gap item `stitching pain` that has no applicable entry
- **WHEN** the approval of `stitching pain` is previewed
- **THEN** the report lists that plan with 1 affected item
- **AND** `plan show` for that plan is unchanged

#### Scenario: Older plan reported with its pinned version
- **GIVEN** a plan pinned to glossary version 1 with a gap item `stitching pain`, and the latest version 4
- **WHEN** the approval of `stitching pain` is previewed
- **THEN** the plan is listed with pinned version 1, `versionsBehind` 3 and 1 affected item

### Requirement: Consistent preview under concurrent changes
A preview SHALL read the snapshots, the glossary and the stored plans in one read transaction and SHALL report the version `L` it read. It SHALL state that a change committed after the preview may produce a different version or be refused, and that the real change validates again under the lock. A preview SHALL never authorize the change.

#### Scenario: Approval committed after a preview
- **GIVEN** a preview of an approval that reported version 3 would be created
- **WHEN** another approval commits version 3 before the previewed approval runs
- **THEN** the previewed approval creates version 4, or is refused with the diagnostic of its own validation

### Requirement: Preview refuses what the change would refuse
A preview of an approval or retirement that would be refused SHALL fail with the same diagnostic and exit code as the change itself, and write nothing. Examples are a duplicate active entry and an unknown or already retired entry.

#### Scenario: Preview of a duplicate approval
- **GIVEN** an active entry for `stitching pain` in the same language pair and context
- **WHEN** the approval of another target term for it is previewed
- **THEN** stderr states that an active entry exists and must be retired first
- **AND** the process exits with code 2
