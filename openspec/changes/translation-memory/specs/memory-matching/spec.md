# Spec Delta

## Purpose

Finds translation-memory evidence for source rows by context tier and decides, under explicit rules, whether a match may be reused automatically, only suggested, or offered as a hint. Every result explains its tier, competing forms and dependencies.

## ADDED Requirements

### Requirement: Match key normalization
Match keys SHALL compare text after Unicode NFC normalization, removal of leading and trailing white space and collapsing of internal white-space runs to one space, without case folding (`tm-key-v1`). Normalization SHALL apply only to keys; stored and reported text SHALL stay verbatim.

#### Scenario: Decomposed and spaced text matches
- **GIVEN** evidence for source text `Café  restless` written with a combining acute accent and two spaces
- **WHEN** a row with source text `Café restless` in precomposed form and the same context is looked up
- **THEN** the evidence matches
- **AND** the reported source text of the evidence is the original decomposed, double-spaced value

#### Scenario: Case is significant
- **GIVEN** evidence for source text `Morning`
- **WHEN** a row with source text `morning` and the same context is looked up
- **THEN** that evidence does not match at any tier

### Requirement: Context tiers
Each row SHALL have up to four context keys, from most to least specific: `EXACT_PATH` (the normalized source texts from its root to itself), `CHAPTER_PARENT` (root, parent and own text), `PARENT` (parent and own text) and `TEXT` (own text). A root's parent is a distinct none value. A `FLAT` row SHALL have only `EXACT_PATH` and `TEXT`; an `UNRESOLVED` row only `TEXT`. Keys SHALL NOT include native IDs or row keys.

#### Scenario: Same label under different parents
- **GIVEN** evidence for `restless` under `Sleep > night` and a gap row `restless` under `Sleep > morning`
- **WHEN** the gap row is looked up
- **THEN** the best tier is `TEXT`
- **AND** no `PARENT`, `CHAPTER_PARENT` or `EXACT_PATH` match is reported

#### Scenario: Identical path in another snapshot
- **GIVEN** evidence from snapshot A for the path `Sleep > night > restless`, and snapshot B of the same dataset with a gap row on the same path but a different native ID and row key
- **WHEN** the gap row in B is looked up
- **THEN** the best tier is `EXACT_PATH`

#### Scenario: Flat rows never infer hierarchy
- **GIVEN** flat-path evidence for `SLEEP - restless - night`
- **WHEN** a flat row `SLEEP - restless - morning` is looked up
- **THEN** no `PARENT` or `CHAPTER_PARENT` key exists for either row
- **AND** the result is `NO_MATCH`

### Requirement: Usable evidence
A lookup SHALL consider only evidence that is published, permitted by its reuse scope for the target row's dataset, in the same source and target language, and not sourced from the target row itself (same snapshot and row key). Evidence that is `FLAGGED` or `REJECTED` SHALL be counted as excluded, not as support.

#### Scenario: Cross-dataset evidence without permission
- **GIVEN** exact-path evidence from dataset `a` with reuse scope `DATASET:a`
- **WHEN** a row with the same path in dataset `b` is looked up
- **THEN** that evidence is not used and is not listed
- **AND** the result is `NO_MATCH` if no other evidence exists

#### Scenario: Cross-dataset evidence with permission
- **GIVEN** the same evidence with reuse scope `ANY_DATASET`
- **WHEN** the dataset `b` row is looked up
- **THEN** the best tier is `EXACT_PATH`
- **AND** the evidence's source dataset `a` is reported with it

#### Scenario: Different source language
- **GIVEN** exact-path evidence from an `en` dataset with scope `ANY_DATASET`
- **WHEN** a row of a `de` dataset with identical source texts is looked up
- **THEN** the evidence is not used

#### Scenario: A row does not match itself
- **GIVEN** a row with a supplied label whose evidence is in memory
- **WHEN** that row is looked up with `--rows all`
- **THEN** its own evidence is not used

### Requirement: Competing forms and support
At each tier the usable evidence SHALL be grouped into target forms by normalized target text. A form's support SHALL be the number of distinct `EXACT_PATH` keys among its evidence. Forms SHALL be ordered by descending support, then by normalized text in code-point order, and each SHALL report a verbatim representative text, its support and its evidence IDs.

#### Scenario: Repeated snapshots do not inflate support
- **GIVEN** evidence for one path from two snapshots of the same dataset, with the same target form
- **WHEN** a row with that path is looked up
- **THEN** the form's support is 1
- **AND** both evidence IDs are listed as dependencies

### Requirement: Upstream evidence class
Rule `upstream-v1` SHALL classify each evidence entry by the last white-space-separated token of its literal upstream tag, compared case-insensitively: `path` → `PATH`, `parent+text` → `PARENT_TEXT`, `text` → `TEXT`, any other token → `UNRECOGNIZED`, and a missing or blank tag → `MISSING`. The class SHALL be reported apart from the computed match tier and the quality state, and the literal tag SHALL stay unchanged.

#### Scenario: Synthesis tag
- **GIVEN** evidence with the upstream tag `7.0 parent+text`
- **WHEN** it is looked up or exported
- **THEN** its upstream class is `PARENT_TEXT`
- **AND** its tag is reported as `7.0 parent+text`

#### Scenario: Missing and unknown tags
- **GIVEN** evidence without a tag and evidence tagged `7.0 manual`
- **WHEN** they are classified
- **THEN** their classes are `MISSING` and `UNRECOGNIZED`

### Requirement: Evidence policy caps
Each evidence entry SHALL receive the cap (`NONE`, `SUGGESTION` or `HINT`) that the evidence policy of its own source dataset assigns to its upstream class, using the policy version in force at the memory revision being read. Without a stored policy the default `upstream-default-v1` applies: `PATH` → `NONE`; `PARENT_TEXT` → `SUGGESTION`; `TEXT`, `UNRECOGNIZED` and `MISSING` → `HINT`. `NONE` means no additional restriction, not unconditional reuse.

#### Scenario: Policy of the owning dataset applies
- **GIVEN** `ANY_DATASET` evidence from dataset `a` without a tag, a policy for `b` capping `MISSING` at `NONE`, and no policy for `a`
- **WHEN** a dataset `b` row on the same path is looked up
- **THEN** the evidence has cap `HINT` from the default policy of `a`
- **AND** the decision is `HINT`

#### Scenario: Historical policy for a historical revision
- **GIVEN** a policy version for `a` recorded at memory revision 3 and a newer one at revision 5
- **WHEN** a lookup reads revision 4
- **THEN** the caps of the version recorded at revision 3 apply

### Requirement: Reuse decisions
The best tier is the most specific with usable evidence. If its usable evidence, whatever its caps, has several forms, the decision SHALL be `CONFLICT`. Otherwise `REUSABLE` SHALL require, among evidence capped `NONE`: one entry at `EXACT_PATH`, or support passing `agree-v1` at `CHAPTER_PARENT`. `SUGGESTION` SHALL require evidence capped `NONE` or `SUGGESTION` at `EXACT_PATH`, `CHAPTER_PARENT` or `PARENT`. Otherwise `HINT`; no evidence gives `NO_MATCH`.

#### Scenario: Unambiguous exact path
- **GIVEN** one active exact-path evidence entry tagged `path` for a gap row
- **WHEN** the row is looked up
- **THEN** the decision is `REUSABLE` with tier `EXACT_PATH`

#### Scenario: Disagreement on the exact path
- **GIVEN** two exact-path evidence entries with different target forms
- **WHEN** the row is looked up
- **THEN** the decision is `CONFLICT`
- **AND** both forms are listed with their support and evidence IDs

#### Scenario: Parent-only match is a suggestion
- **GIVEN** active `PARENT` evidence tagged `path` with one form and no more specific evidence
- **WHEN** the row is looked up
- **THEN** the decision is `SUGGESTION` with tier `PARENT`

#### Scenario: Text-only match is a hint with competing forms
- **GIVEN** `TEXT` evidence with forms `ночью` (support 3) and `ночь` (support 1)
- **WHEN** the row is looked up
- **THEN** the decision is `HINT`
- **AND** both forms are listed, `ночью` first

#### Scenario: Full path does not upgrade weak upstream evidence
- **GIVEN** one active exact-path evidence entry tagged `7.0 text`
- **WHEN** the row is looked up
- **THEN** the decision is `HINT` with tier `EXACT_PATH`
- **AND** the result states `cappedBy` `UPSTREAM_EVIDENCE_POLICY` and the policy version

#### Scenario: Parent-and-text upstream evidence is a suggestion
- **GIVEN** one active exact-path evidence entry tagged `7.0 parent+text`
- **WHEN** the row is looked up
- **THEN** the decision is `SUGGESTION`

#### Scenario: One strong entry suffices
- **GIVEN** two agreeing exact-path entries, one tagged `path` and one tagged `text`
- **WHEN** the row is looked up
- **THEN** the decision is `REUSABLE`
- **AND** the form reports support per upstream class

#### Scenario: Weak evidence still reveals a conflict
- **GIVEN** an exact-path entry tagged `path` and a disagreeing one tagged `text`
- **WHEN** the row is looked up
- **THEN** the decision is `CONFLICT`

#### Scenario: Trusted untagged fixture evidence
- **GIVEN** an untagged exact-path JSONL entry of dataset `mem-a`, and a policy for `mem-a` capping `MISSING` at `NONE`
- **WHEN** the row is looked up
- **THEN** the decision is `REUSABLE`
- **AND** without that policy it is `HINT`

#### Scenario: Policy cannot override restrictions
- **GIVEN** a policy capping every class at `NONE`
- **WHEN** rows are looked up where the only exact-path evidence is out of scope, or rejected, or the row is quarantined, or the only evidence is at the `TEXT` tier, or two forms disagree
- **THEN** none of them is `REUSABLE`
- **AND** their decisions are `NO_MATCH`, `NO_MATCH`, `QUARANTINED`, `HINT` and `CONFLICT` respectively

### Requirement: Chapter and parent agreement rule
Rule `agree-v1` SHALL pass when the `CHAPTER_PARENT` tier has exactly one form, that form has support of at least 2 counted over evidence capped `NONE`, and the tier has no excluded evidence. The rule version SHALL be reported with every `CHAPTER_PARENT` result.

#### Scenario: Agreement from two paths
- **GIVEN** two active evidence entries tagged `path` on different paths sharing root, parent and text, with the same form
- **WHEN** a gap row with the same root, parent and text but a third path is looked up
- **THEN** the decision is `REUSABLE` with tier `CHAPTER_PARENT` and rule `agree-v1`

#### Scenario: Single support is only a suggestion
- **GIVEN** one active evidence entry at the `CHAPTER_PARENT` tier
- **WHEN** the row is looked up
- **THEN** the decision is `SUGGESTION`

#### Scenario: Excluded evidence blocks agreement
- **GIVEN** two agreeing active entries and one rejected entry at the `CHAPTER_PARENT` tier
- **WHEN** the row is looked up
- **THEN** the decision is `SUGGESTION`
- **AND** one excluded entry is reported

### Requirement: Lookup command
`repertory memory lookup` SHALL require `--dataset` and accept `--snapshot`, `--rows gaps|all` (default `gaps`), `--all-scopes`, a repeatable `--row <row key>`, `--workspace`, and either `--json` or `--jsonl`. It SHALL select rows of the default working scope unless `--all-scopes` is given. It SHALL be read-only: it takes no lock and writes no file, candidate or cache entry.

#### Scenario: Summary report
- **GIVEN** memory built from the synthetic fixture
- **WHEN** the user runs `repertory memory lookup --dataset synthesis-fixture --json`
- **THEN** stdout contains one JSON document with the snapshot reference, memory revision, rule versions and counts of selected rows by tier and decision
- **AND** the workspace database is byte-for-byte unchanged

#### Scenario: Per-row results
- **WHEN** the user runs the same lookup with `--jsonl`
- **THEN** stdout contains one JSON object per selected row in source order, each with the row key, native ID, source text, tier, decision, forms and excluded count

#### Scenario: Unknown row key
- **WHEN** the user passes `--row r999999` that is not in the snapshot
- **THEN** stderr names the unknown row key
- **AND** the process exits with code 2

#### Scenario: Conflicting output options
- **WHEN** the user passes both `--json` and `--jsonl`
- **THEN** the process exits with code 2

### Requirement: Quarantined rows are not matched
A lookup SHALL report a quarantined target row with decision `QUARANTINED` and its reasons, and SHALL NOT match it.

#### Scenario: Quarantined gap row
- **GIVEN** a gap row with `ANCESTOR_QUARANTINED`
- **WHEN** it is looked up
- **THEN** its decision is `QUARANTINED`
- **AND** no forms are reported

### Requirement: Dependencies and determinism
Each per-row result SHALL list the evidence IDs it depends on, and the report SHALL state the memory revision, `tm-key-v1`, `agree-v1`, `upstream-v1` and the evidence policy version applied per source dataset. Looking up the same rows in an unchanged workspace SHALL produce byte-identical output.

#### Scenario: Repeatable output
- **GIVEN** an unchanged workspace
- **WHEN** the same `--jsonl` lookup runs twice
- **THEN** both outputs are byte-identical

#### Scenario: Rejection changes dependents only
- **GIVEN** a `REUSABLE` row that depends on evidence E, and another row that does not
- **WHEN** E is rejected and both rows are looked up again
- **THEN** the first row's result changes and no longer lists E as support
- **AND** the second row's result is unchanged

### Requirement: Lookup states no accuracy
Every lookup report SHALL state that a reuse decision describes evidence and context agreement only, and that it is not a human review or an accuracy judgment.

#### Scenario: Notice in text output
- **WHEN** the user runs `repertory memory lookup` without `--json` or `--jsonl`
- **THEN** stdout contains the notice that reuse decisions are not human review
