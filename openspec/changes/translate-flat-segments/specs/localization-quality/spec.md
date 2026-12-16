# Spec Delta

## ADDED Requirements

### Requirement: Incomplete assembled paths
A successful `FLAT_SEGMENT` candidate whose `targetPath` is null because an ancestor lacks a successful candidate in the run SHALL receive the advisory code `PATH_INCOMPLETE`. `SEGMENTS_MERGED` SHALL compare a `FLAT_SEGMENT` candidate's own source and target texts. `INCONSISTENT_HEADING` SHALL NOT apply to `FLAT_SEGMENT` candidates.

#### Scenario: Ancestor failed
- **GIVEN** a successful `FLAT_SEGMENT` candidate whose parent row's work item failed
- **WHEN** quality is requested
- **THEN** it carries `PATH_INCOMPLETE`, and its candidate quality is unchanged

#### Scenario: Merged label
- **GIVEN** a `FLAT_SEGMENT` candidate with text `menses, during` translated as `во время менструации`
- **WHEN** quality is requested
- **THEN** it carries `SEGMENTS_MERGED`
