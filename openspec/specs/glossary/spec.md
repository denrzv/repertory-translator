# glossary Specification

## Purpose

Proposes recurring source terms as reviewable glossary candidates with frequencies and observed translations, and keeps approved, versioned terminology decisions separate from those candidates, from memory evidence and from any request cache.

## Requirements

### Requirement: Glossary candidate report
`repertory glossary candidates` SHALL require `--dataset` and accept `--snapshot`, `--all-scopes`, `--min-frequency` (default 3), `--max-words` (1–3, default 3), `--limit` (default 200), `--workspace` and either `--json` or `--jsonl`. It SHALL be read-only and SHALL NOT store candidates.

#### Scenario: Candidates do not change the workspace
- **GIVEN** memory built from the synthetic fixture
- **WHEN** the user runs `repertory glossary candidates --dataset synthesis-fixture --jsonl`
- **THEN** stdout contains one JSON object per candidate
- **AND** the workspace database is byte-for-byte unchanged
- **AND** `repertory glossary list` reports no entries

### Requirement: Candidate extraction
Rule `gloss-cand-v1` SHALL split each normalized source text of the selected eligible rows into words of letters and digits, lower-case them, and form contiguous sequences of 1 to `--max-words` words that neither start nor end with a stop word of the source language. A term's frequency is the number of rows containing it; its gap frequency counts rows without a supplied label.

#### Scenario: Frequencies over rows
- **GIVEN** rows `stitching pain`, `Stitching pain, night` and `pain` without supplied labels
- **WHEN** candidates are extracted with `--min-frequency 2`
- **THEN** `pain` has frequency 3 and `stitching pain` has frequency 2, each with an equal gap frequency
- **AND** `stitching` has frequency 2

#### Scenario: Stop words at the edges
- **GIVEN** rows containing `worse from motion` at least three times
- **WHEN** candidates are extracted
- **THEN** `worse from motion` is a candidate
- **AND** `from motion` and `worse from` are not

#### Scenario: Quarantined rows ignored
- **GIVEN** a term that occurs only in quarantined rows
- **WHEN** candidates are extracted
- **THEN** the term is not reported

### Requirement: Observed target forms
Each candidate SHALL list the target forms of usable evidence (as defined for lookup, for the candidate's dataset) whose whole normalized source text equals the term ignoring case, with support counts in total and per upstream class, and the number of usable evidence entries whose source text contains the term. It SHALL NOT align terms inside longer labels.

#### Scenario: Whole-label evidence only
- **GIVEN** active evidence `stitching pain` → `колющая боль` and `stitching pain, night` → `колющая боль ночью`
- **WHEN** candidates are extracted
- **THEN** the candidate `stitching pain` lists the form `колющая боль` with support 1
- **AND** reports two evidence entries containing the term

#### Scenario: Rejected evidence not offered
- **GIVEN** the only whole-label evidence for a term is rejected
- **WHEN** candidates are extracted
- **THEN** the candidate lists no target form

### Requirement: Candidate ordering and limit
Candidates SHALL have frequency of at least `--min-frequency`, be ordered by descending gap frequency, then descending frequency, then term in code-point order, and be cut to `--limit`. The report SHALL state the rule version, the memory revision, the current glossary version and whether each term has an active approved entry.

#### Scenario: Deterministic order
- **GIVEN** an unchanged workspace
- **WHEN** candidates are extracted twice with the same options
- **THEN** both outputs are byte-identical and in the specified order

### Requirement: Approved glossary entries
`repertory glossary approve` SHALL require `--source-language`, `--target-language`, `--source-term` and `--target-term`, and accept `--dataset`, `--chapter-context <root source text>` and `--note`. It SHALL take the workspace lock and record an entry with a new glossary version. Approval records the owner's terminology decision only.

#### Scenario: Approve a term
- **WHEN** the user runs `repertory glossary approve --source-language en --target-language ru --source-term "stitching pain" --target-term "колющая боль"`
- **THEN** a glossary entry with status `APPROVED` is recorded in glossary version 1
- **AND** no evidence status or quality changes

#### Scenario: Context-scoped entry
- **WHEN** the user approves `drawing` → `тянущая` with `--dataset synthesis --chapter-context "Back"`
- **THEN** the entry records the dataset and chapter context as its constraints

#### Scenario: Duplicate active entry
- **GIVEN** an approved entry for the same language pair, normalized source term, dataset and chapter context
- **WHEN** the user approves another target term for it
- **THEN** stderr states that an active entry exists and must be retired first
- **AND** the process exits with code 2

### Requirement: Glossary versions are append-only
Every approval or retirement SHALL create the next glossary version. `repertory glossary retire --entry <id> --reason <text>` SHALL mark an entry retired from the new version on. Entries SHALL never be edited or deleted, and `repertory glossary list` SHALL accept `--version` to show the active entries of any past version.

#### Scenario: Retire and list history
- **GIVEN** an entry approved in version 1
- **WHEN** it is retired, creating version 2
- **THEN** `repertory glossary list --version 1` shows it as active
- **AND** `repertory glossary list` shows no active entry

### Requirement: Glossary separate from memory and cache
Glossary entries SHALL be stored apart from candidates, evidence and decisions. Building memory, extracting candidates or looking up rows SHALL NOT create glossary entries. Approved entries SHALL NOT count as memory evidence or support. The workspace SHALL contain no request cache.

#### Scenario: Approved term is not memory evidence
- **GIVEN** an approved entry `stitching pain` → `колющая боль` and no evidence for a gap row `stitching pain`
- **WHEN** that row is looked up
- **THEN** the decision is `NO_MATCH`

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
