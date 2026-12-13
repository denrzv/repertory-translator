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
