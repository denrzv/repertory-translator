# Spec Delta

## MODIFIED Requirements

### Requirement: Translation units and context hashes
Each scheduled item SHALL reference a translation unit identified by `tu-id-v1`. The identity covers the language pair, the strategy, and the verbatim ancestor and source texts: `TREE_LABEL` with ancestors for `RESOLVED` and segment-strategy rows, `FLAT_PATH` without ancestors for other `FLAT` rows. It SHALL NOT cover glossary entries or memory hints. Each item SHALL also carry a context hash over its unit, effective input, applicable glossary entries, memory result and eligibility values.

#### Scenario: Identical paths share a unit
- **GIVEN** two gap rows with distinct row keys and identical verbatim ancestor and source texts
- **WHEN** a plan is created
- **THEN** both items reference the same unit
- **AND** the report counts 2 items and 1 unit

## ADDED Requirements

### Requirement: Segment strategy for flat paths
`plan preview` and `plan create` SHALL accept `--flat-strategy path|segments`, default `path`, recorded in the plan definition. With `segments`, a `FLAT` row's derived parent SHALL be the longest proper top-level prefix of its path equal, segment by segment, to another row's path in the snapshot, choosing the lowest source position. Its unit SHALL be `TREE_LABEL`, with the verbatim remainder after that prefix and separator as text and the parent's verbatim path as its only ancestor.

#### Scenario: Nodes with existing and missing parents
- **GIVEN** a flat snapshot with rows `Sleep`, `Sleep, deep`, `Sleep, deep, menses, during` and `Sleep, dreams, banquet, of being at a`, and no row `Sleep, dreams` or `Sleep, dreams, banquet`
- **WHEN** a plan is created with `--flat-strategy segments`
- **THEN** `Sleep` has text `Sleep` and no ancestor, and `Sleep, deep` has text `deep` with ancestor `Sleep`
- **AND** `Sleep, deep, menses, during` has text `menses, during` with ancestor `Sleep, deep`
- **AND** `Sleep, dreams, banquet, of being at a` has text `dreams, banquet, of being at a` with ancestor `Sleep`
- **AND** each item records its derived parent row key, or none

#### Scenario: Default unchanged
- **GIVEN** the same snapshot
- **WHEN** a plan is created without `--flat-strategy`
- **THEN** every flat row is a `FLAT_PATH` unit, items carry no `flatParentRowKey`, and the plan digest equals that of the same plan before this change

#### Scenario: Explicit trees unaffected
- **GIVEN** a snapshot with explicit parents
- **WHEN** a plan is created with `--flat-strategy segments`
- **THEN** its `RESOLVED` rows remain `TREE_LABEL` units

### Requirement: No whole-path memory reuse for segment units
A segment-strategy row with a derived parent SHALL NOT route to `MEMORY` and SHALL transmit no memory hints, because its memory result describes the whole path, not its unit text. Its applicable glossary entries SHALL be matched against its unit text only. It SHALL route to `PROVIDER`, or to `UNMATCHED` in a memory-only plan, and keep its memory decision for reporting. A segment-strategy row without a parent keeps normal memory routing.

#### Scenario: Reusable whole-path evidence for a child segment
- **GIVEN** reusable exact-path evidence translating `Sleep, deep` as `Сон, глубокий`, and rows `Sleep` and `Sleep, deep`
- **WHEN** a plan is created with `--flat-strategy segments`
- **THEN** the item for `Sleep, deep` routes to `PROVIDER` with no reuse text and no hints, while its memory decision is still reported
- **AND** a mock run exports `Sleep, deep` with a `targetPath` that contains `Сон` exactly once from its parent

#### Scenario: Glossary term only in the parent
- **GIVEN** an approved glossary entry for `sleep` and rows `Sleep` and `Sleep, deep`
- **WHEN** a plan is created with `--flat-strategy segments`
- **THEN** the entry applies to the item of `Sleep` and not to the item of `Sleep, deep`
