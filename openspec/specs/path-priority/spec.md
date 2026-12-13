# path-priority Specification

## Purpose

Orders planned gaps by how many complete localized paths filling them would produce. It reports the current and projected label, full-path and remedy-linked path counts, so that a plan shows its expected coverage gain without overstating it.

## Requirements

### Requirement: Missing set of a path
For each `RESOLVED` row, its missing set SHALL be the gap rows among its ancestors and itself that are not assumed filled. A `FLAT` row's missing set SHALL be itself if it is a gap, otherwise empty. An `UNRESOLVED` row has no complete path and SHALL be ignored for credit and projection.

#### Scenario: Missing set through two gaps
- **GIVEN** a labeled root `Day`, a gap `Weather` and a gap `Rain` below `Weather`
- **WHEN** missing sets are computed
- **THEN** the missing set of `Rain` is {`Weather`, `Rain`} and that of `Weather` is {`Weather`}

### Requirement: Exact missing counts
The planner SHALL keep the exact size of every row's missing set, without any cap, and SHALL update it exactly when gaps are assumed filled. Credits and projections SHALL be derived from these exact counts. After every round, the incrementally maintained counts and credits SHALL equal a full recomputation from the rows assumed filled so far.

#### Scenario: Three gaps on one path
- **GIVEN** a labeled root, a chain of gaps `A`, `B` and `C` below it, and a labeled leaf `D` below `C`
- **WHEN** missing counts are computed
- **THEN** the counts of `A`, `B`, `C` and `D` are 1, 2, 3 and 3
- **AND** the credits of `A`, `B` and `C` are 1, 0 and 0

#### Scenario: Deep path after one fill
- **GIVEN** the same chain
- **WHEN** `A` is assumed filled
- **THEN** the counts of `B`, `C` and `D` are 1, 2 and 2
- **AND** the credits of `B` and `C` are 1 and 0
- **AND** neither `C` nor `D` is projected complete

#### Scenario: Deep path after two fills
- **GIVEN** the same chain with `A` and `B` assumed filled
- **WHEN** credits are recomputed
- **THEN** the credit of `C` is 2 (`C` and `D`)

#### Scenario: Unscheduled gap ancestor
- **GIVEN** an unselected gap `U`, a scheduled gap `X` below it and a labeled child `Y` below `X`, in a plan selected with `--subtree` set to `X`
- **WHEN** the plan is ranked and projected
- **THEN** `X` has credit 0 in every round
- **AND** `AFTER_PLAN` counts neither `X` nor `Y` as complete

#### Scenario: Incremental results equal full recomputation
- **GIVEN** generated trees with chains of up to 12 gaps, unscheduled gap ancestors and several gaps per path
- **WHEN** they are ranked with batch sizes 1 and 100
- **THEN** after every round the missing counts, single missing nodes and credits equal those of a full recomputation

### Requirement: Sole-gap credit
A gap's credit SHALL be the number of rows whose missing set consists of that gap alone, counting every row of the snapshot, whether selected or not. Rows with two or more missing nodes SHALL NOT be credited to any gap.

#### Scenario: Missing parent completes two paths
- **GIVEN** a labeled root, a gap parent and a labeled child below it
- **WHEN** credits are computed
- **THEN** the parent's credit is 2 (the parent and the child)

#### Scenario: Blocked gap has no credit
- **GIVEN** a gap `Weather` and a gap `Rain` below it, with nothing else missing
- **WHEN** credits are computed
- **THEN** `Weather` has credit 1 and `Rain` has credit 0

### Requirement: Round-based ranking
With `--priority path-coverage` (the default), items SHALL be ordered in rounds of `--rank-batch-size` items (1–10,000, default 100). Each round SHALL rank the remaining items by descending credit, ascending depth, native ID and row key in code-point order. Native IDs compare integers numerically, before all text values in code-point order. The top items fill the round, are assumed filled, and every credit is recomputed.

#### Scenario: Recalculated after a round
- **GIVEN** a gap `Weather` (credit 1) with a gap child `Rain` (credit 0) whose labeled child would complete with `Rain`, and an unrelated gap with credit 1
- **WHEN** a plan is ranked with `--rank-batch-size 1`
- **THEN** round 1 holds whichever credit-1 gap has the lower depth, native ID and row key
- **AND** once `Weather` has been placed, `Rain` is ranked with credit 2

#### Scenario: Deterministic ties
- **GIVEN** two gaps with equal credit and depth and native IDs `10` and `9`
- **WHEN** they are ranked
- **THEN** the gap with native ID `9` comes first

#### Scenario: Integer IDs before text IDs
- **GIVEN** two gaps with equal credit and depth, with native IDs `"a1"` (text) and `500` (integer)
- **WHEN** they are ranked
- **THEN** the gap with native ID `500` comes first

### Requirement: Memory items placed first
`MEMORY` items SHALL come first in source order with round 0, and SHALL be assumed filled before round 1. The other items (`PROVIDER` or `UNMATCHED`) SHALL follow in ranked order. The ranking of `UNMATCHED` items assumes, for ordering only, that each round's items are filled; their recorded credits SHALL be marked as hypothetical.

#### Scenario: Memory item unblocks a provider item
- **GIVEN** a `REUSABLE` gap parent and a `NO_MATCH` gap child under it
- **WHEN** a plan is ranked
- **THEN** the parent is item 1 in round 0
- **AND** the child is ranked in round 1 with credit 1

### Requirement: Source-order priority
With `--priority source`, items SHALL keep the `MEMORY`-first rule and otherwise follow source order. Credits are still computed and reported, as in a single round.

#### Scenario: Source priority keeps input order
- **GIVEN** gaps in source order `c`, `a`, `b` with different credits
- **WHEN** a plan is ranked with `--priority source`
- **THEN** the items appear in the order `c`, `a`, `b`

### Requirement: Item credit and round recorded
Each item SHALL record its round and its credit at the time it was ranked. The report SHALL give, for the first round, the number of items, their source code points and their summed credit.

#### Scenario: First-round figures
- **GIVEN** a plan with more than 100 provider items
- **WHEN** it is previewed with the default batch size
- **THEN** the report shows the item count 100, the code points and the summed credit of round 1

### Requirement: Projection stages
The report SHALL count the complete paths at three stages, each with its basis:
- `CURRENT` (`OBSERVED`): nothing assumed filled
- `AFTER_MEMORY` (`ASSUMES_MEMORY_APPLIED`): the `MEMORY` items assumed filled
- `AFTER_PLAN` (`ASSUMES_MEMORY_APPLIED_AND_PROVIDER_ITEMS_FILLED`): the `MEMORY` and `PROVIDER` items assumed filled

`UNMATCHED` items SHALL never be assumed filled in any stage.

#### Scenario: Projection equals coverage after filling
- **GIVEN** a fixture whose gaps are all scheduled and none quarantined
- **WHEN** a plan is previewed
- **THEN** the projected complete paths after the plan equal the rows with a `RESOLVED` or `FLAT` path in the reporting scope

### Requirement: Exact projected path gains
Projections SHALL count, in the plan's reporting scope, rows whose missing set is empty, never summed credits, so a row whose two missing nodes are filled in the same round counts once.

#### Scenario: Two gaps filled in one round
- **GIVEN** a labeled root, gaps `Weather` and `Rain` (child of `Weather`), and a labeled child of `Rain`
- **WHEN** both gaps are in one round
- **THEN** the summed credit of the round is 1
- **AND** the projected gain after the plan is 3 complete paths

### Requirement: Memory-only projections
In a memory-only plan, `AFTER_PLAN` SHALL equal `AFTER_MEMORY`. The report MAY add the complete paths if every `UNMATCHED` item were filled, only as a separate figure with basis `HYPOTHETICAL_UNMATCHED_FILLED`, never as `AFTER_PLAN`.

#### Scenario: Unmatched items not projected as filled
- **GIVEN** a labeled root, a `REUSABLE` gap `Weather` and a `NO_MATCH` gap `Rain` below it, with a labeled child of `Rain`
- **WHEN** a memory-only plan is previewed with `--json`
- **THEN** `AFTER_MEMORY` and `AFTER_PLAN` each add 1 complete path to `CURRENT` (`Weather`)
- **AND** the `HYPOTHETICAL_UNMATCHED_FILLED` figure adds 3 complete paths and is labeled hypothetical

### Requirement: Label and remedy-linked projections
Next to the path counts, the report SHALL give supplied labels, gaps and scheduled gaps. For snapshots with remedy links, it SHALL also give the current and projected complete paths of rows with a resolved, eligible remedy link. The remedy-linked counts SHALL be not applicable otherwise.

#### Scenario: Remedy-linked gain
- **GIVEN** a Synthesis fixture whose gap row has a resolved, eligible remedy link and an otherwise complete path
- **WHEN** a plan that schedules the gap is previewed
- **THEN** the remedy-linked complete paths increase by 1 in the projection after the plan

### Requirement: Projections are not quality claims
The report SHALL state that a projected complete path assumes the items of its stage later receive a label, and that it says nothing about the accuracy of that label.

#### Scenario: Projection notice in JSON
- **WHEN** a plan is previewed with `--json`
- **THEN** each projection stage names its basis
- **AND** the projection object states `NOT_A_QUALITY_CLAIM`

### Requirement: Cumulative projection per round
The planner SHALL compute the cumulative complete paths after each round, in the reporting scope, so that the gain of any round prefix is exact. This figure is available to tests through the domain API. It is not a CLI output.

#### Scenario: Prefix gain equals a recomputation
- **GIVEN** the `plan-tree.jsonl` fixture ranked with `--rank-batch-size 1`
- **WHEN** the cumulative complete paths after round `k` are read for every `k`
- **THEN** each equals the coverage of a copy of the fixture in which the `MEMORY` items and the first `k` ranked items are labeled
