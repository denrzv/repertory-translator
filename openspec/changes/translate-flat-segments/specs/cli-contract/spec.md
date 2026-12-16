# Spec Delta

## ADDED Requirements

### Requirement: Assembled segment paths in export
Each exported row of a plan item with a recorded `flatParentRowKey` field (segment strategy) SHALL carry `targetPath`. It is the `targetPath` of its derived parent row followed by `, ` and its own target text, or its own target text when it has no parent, using only successful candidates of the same run. When the parent row has no successful candidate in the run or no `targetPath`, `targetPath` SHALL be null. Other rows SHALL carry a null `targetPath`.

#### Scenario: Assembled path
- **GIVEN** a run whose successful candidates translate `Sleep` as `Сон`, `deep` under `Sleep` as `глубокий` and `menses, during` under `Sleep, deep` as `менструация, во время`
- **WHEN** the run is exported
- **THEN** the row `Sleep, deep, menses, during` has `targetPath` `Сон, глубокий, менструация, во время` and `targetText` `менструация, во время`

#### Scenario: Missing ancestor
- **GIVEN** the same run without a successful candidate for `Sleep, deep`
- **WHEN** the run is exported
- **THEN** the row `Sleep, deep, menses, during` is exported with its own `targetText` and a null `targetPath`
