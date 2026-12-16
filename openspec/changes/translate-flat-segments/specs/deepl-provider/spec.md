# Spec Delta

## ADDED Requirements

### Requirement: Segment units carry their parent path
`FLAT_SEGMENT` items SHALL share a DeepL request only when their parent path and glossary are equal, and SHALL carry that verbatim parent path as `context`. A `FLAT_SEGMENT` item without a parent SHALL be sent without `context`. The `flatPathContext` setting SHALL NOT apply to `FLAT_SEGMENT` items.

#### Scenario: Siblings under one parent
- **GIVEN** `FLAT_SEGMENT` items `menses, during` and `dinner, after` with parent `Sleep, deep`, and `deep` with parent `Sleep`
- **WHEN** requests are built for DeepL
- **THEN** the first two share one request with `context` `Sleep, deep`, and `deep` is in another request with `context` `Sleep`
