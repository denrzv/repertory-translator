# localization-quality Specification

## Purpose

Help the owner identify questionable Russian candidates in a stored run while preserving source identity, provenance and unresolved concerns.

## Requirements

### Requirement: Structural integrity

Reporting and export SHALL check every successful candidate against its run, plan, snapshot, row, unit and effective input and require a nonblank target. A missing, duplicate or mismatched result for a successful planned row SHALL fail the read with exit 3 without publishing a file. Existing provider mapping checks remain in force. Pending, failed, stale, unmatched and unresolved work SHALL remain in coverage accounting.

#### Scenario: Broken binding
- **GIVEN** a candidate linked to another row's effective input or containing only whitespace
- **WHEN** quality is requested or export is attempted
- **THEN** the command exits 3 without a success report or export file

#### Scenario: Partial execution
- **GIVEN** two successful rows sharing one input, one failed item and one pending item
- **WHEN** quality is requested
- **THEN** both successful rows are checked separately and coverage shows the failure and pending work

### Requirement: Offline risk flags

Each provider, mock and memory candidate SHALL receive deterministic, distinct risk codes based on the stored source, its context and Russian target. Check explicit digit changes, negation, side, time, improvement or worsening, and suspicious script. Include the pilot risks of overstated relief and unsupported anatomical specificity. A flag indicates a possible problem. An empty set SHALL NOT imply semantic, clinical or human verification.

#### Scenario: Pilot signals
- **WHEN** improvement becomes disappearance, or a digestive symptom specifies an abdomen absent from source and ancestors
- **THEN** the respective candidates carry RELIEF_STRENGTH or ADDED_ANATOMY
- **AND** anatomy already stated by the parent does not trigger that addition

#### Scenario: Detectable faults
- **WHEN** separate synthetic pairs change 3 to 5, drop explicit negation, swap left and right, swap morning and evening, reverse better and worse, or repeat an untranslated English sentence
- **THEN** the corresponding codes include NUMBER, NEGATION, SIDE, TIME, MODALITY and SCRIPT respectively

#### Scenario: Restraint
- **WHEN** a German left-side cue is correctly rendered in Russian, or a short Latin abbreviation is preserved
- **THEN** those facts alone trigger neither SIDE nor SCRIPT

### Requirement: Preserve unresolved findings

Quality reads SHALL use a single committed snapshot per command, with no external calls, credential access or workspace writes. Findings SHALL remain available for every successful row independently of sampling, without changing candidate quality, provenance, selections or ledger state.

#### Scenario: Memory result
- **GIVEN** a flagged memory result excluded from the review sample
- **WHEN** the unchanged run is exported twice to separate paths
- **THEN** both exports carry identical codes, evidence IDs and IMPORTED_UNVERIFIED quality
- **AND** neither operation changes the workspace
