# Spec Delta

## ADDED Requirements

### Requirement: Segment units carry their parent path
Items of rows planned with the segment strategy SHALL be sent as `TREE_LABEL` items, sharing a request only with items that have the same parent path and glossary and carrying that verbatim parent path as `context`. Such an item without a parent SHALL be sent without `context`. The `flatPathContext` setting SHALL NOT apply to them.

#### Scenario: Siblings under one parent
- **GIVEN** segment-strategy items `menses, during` and `dinner, after` with parent `Sleep, deep`, and `deep` with parent `Sleep`
- **WHEN** requests are built for DeepL
- **THEN** the first two share one request with `context` `Sleep, deep`, and `deep` is in another request with `context` `Sleep`
