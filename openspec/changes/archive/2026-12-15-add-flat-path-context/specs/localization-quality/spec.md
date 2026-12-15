# Spec Delta

## ADDED Requirements

### Requirement: Merged flat-path segments
A flat-path candidate SHALL receive `SEGMENTS_MERGED` when its target has fewer top-level comma-separated segments than its source, ignoring commas inside parentheses. More target segments SHALL NOT be flagged, because Russian punctuation adds commas before subordinate and participial clauses. Tree-label candidates SHALL NOT receive this code.

#### Scenario: Merged segments
- **GIVEN** flat-path candidates `Sleep, deep` => `Спи крепко`, `Sleep, chill (mania-a-potu), during` => `Сон, озноб (mania-a-potu), во время` and `Sleep, dreams, stone lying on him` => `Сон, сны, камень, лежащий на нём`
- **WHEN** quality is requested
- **THEN** only the first carries `SEGMENTS_MERGED`

#### Scenario: Tree labels unaffected
- **GIVEN** a tree-label candidate whose target has fewer commas than its source
- **WHEN** quality is requested
- **THEN** it does not carry `SEGMENTS_MERGED`

### Requirement: Inconsistent flat-path headings
For levels 1 and 2, the run's flat-path candidates sharing the same first one or two source segments SHALL be compared by their target segment at that level. When a group has at least two renderings, every candidate that differs from the majority rendering SHALL receive `INCONSISTENT_HEADING`. Ties SHALL go to the lexicographically smallest rendering. The flags SHALL appear in the report counts and the export, and they SHALL NOT change candidate quality.

#### Scenario: Minority heading rendering
- **GIVEN** three flat-path candidates of source chapter `Sleep` rendered `Сон, …`, `Сон, …` and `Спи, …`, and two sharing source heading `Sleep, waking` rendered `Сон, бодрствование, …` and `Сон, пробуждение, …`
- **WHEN** quality is requested
- **THEN** the `Спи, …` row carries `INCONSISTENT_HEADING`, and of the tied `waking` pair only `пробуждение` does
- **AND** the codes appear in the report counts and the export `qualityFlags`, and candidate quality is unchanged

#### Scenario: Consistent headings
- **GIVEN** flat-path candidates of one chapter that all render the chapter and their shared second heading identically
- **WHEN** quality is requested
- **THEN** none carries `INCONSISTENT_HEADING`
