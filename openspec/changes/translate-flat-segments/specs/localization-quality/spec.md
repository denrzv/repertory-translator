# Spec Delta

## ADDED Requirements

### Requirement: Incomplete assembled paths
A successful segment-strategy candidate whose `targetPath` is null because an ancestor lacks a successful candidate in the run SHALL receive the advisory code `PATH_INCOMPLETE`. `SEGMENTS_MERGED` SHALL also apply to segment-strategy candidates, comparing their own source and target texts. `INCONSISTENT_HEADING` SHALL NOT apply to them.

#### Scenario: Ancestor failed
- **GIVEN** a successful segment-strategy candidate whose parent row's work item failed
- **WHEN** quality is requested
- **THEN** it carries `PATH_INCOMPLETE`, and its candidate quality is unchanged

#### Scenario: Merged label
- **GIVEN** a segment-strategy candidate with text `menses, during` translated as `во время менструации`
- **WHEN** quality is requested
- **THEN** it carries `SEGMENTS_MERGED`
