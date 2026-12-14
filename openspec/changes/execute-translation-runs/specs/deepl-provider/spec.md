# Spec Delta

## MODIFIED Requirements

### Requirement: Ambiguous glossary creation
A creation that times out, loses its connection after sending, receives a `5xx` or receives a successful status with an invalid body SHALL give `AMBIGUOUS` with reason `GLOSSARY_CREATE_UNCERTAIN`; a `201` whose pair or entry count does not match SHALL give `GLOSSARY_MISMATCH`. Its items SHALL NOT be sent with or without a glossary until a later lookup, under new permits, finds the glossary and verifies its content; that lookup may happen on resume.

#### Scenario: Creation times out
- **GIVEN** a stub that receives the creation request and does not answer within the deadline
- **WHEN** the glossary is resolved
- **THEN** the outcome is `AMBIGUOUS` with reason `GLOSSARY_CREATE_UNCERTAIN`
- **AND** the stub records exactly one creation request
- **AND** no translation request for its items is sent

#### Scenario: Invalid successful creation response
- **GIVEN** a stub that answers a creation request with `201` and a body without a glossary ID
- **WHEN** the glossary is resolved twice in the same process with no glossary listed
- **THEN** the first outcome is `AMBIGUOUS` with reason `GLOSSARY_CREATE_UNCERTAIN`
- **AND** the second resolution is refused with reason `GLOSSARY_CREATE_UNRESOLVED`
- **AND** the stub records exactly one creation request

### Requirement: Serialized glossary resolution
Resolutions of the same glossary entry set (the same derived name) SHALL be serialized within the process from the lookup through any creation, so concurrent resolutions never create the same glossary content twice. A lookup permit that expired while waiting SHALL be replaced by a new permit before anything is sent. Resolution state SHALL persist across processes so a later run reconciles an uncertain creation by a lookup instead of recreating it.

#### Scenario: Concurrent resolutions
- **GIVEN** 8 threads resolving the same entry set at the same time, and a stub that lists the glossary only after it was created
- **WHEN** all of them resolve
- **THEN** the stub records exactly one creation request
- **AND** every resolution gives the same verified glossary

## ADDED Requirements

### Requirement: Persistent glossary resolution state
The workspace SHALL record, per entry-set content digest, whether the derived name is claimed and any verified glossary ID, content digest and verification time. On resume, an entry set whose creation was uncertain SHALL be reconciled by a lookup under new permits, and a verified glossary SHALL be reused only after its content is re-verified. A definitively refused creation SHALL NOT be recorded as claimed.

#### Scenario: Verified glossary reused across runs
- **GIVEN** a run that verified a glossary for an entry set and recorded its ID and content digest
- **WHEN** a later run needs the same entry set
- **THEN** it looks up the recorded glossary, re-verifies its content and reuses it without creating one

#### Scenario: Uncertain creation reconciled by a later lookup
- **GIVEN** a run whose creation ended `GLOSSARY_CREATE_UNCERTAIN`, leaving the derived name claimed
- **WHEN** a later run resolves the same entry set and a lookup finds exactly one content-equal glossary
- **THEN** that glossary is verified and reused
- **AND** no creation request is sent

#### Scenario: No glossary found leaves the set unresolved
- **GIVEN** a claimed entry set whose later lookup finds no glossary with the derived name
- **WHEN** a later run resolves it
- **THEN** no creation request is sent
- **AND** the resolution is refused with reason `GLOSSARY_CREATE_UNRESOLVED`

#### Scenario: Refused creation may be attempted again in a later run
- **GIVEN** a creation the provider answered with `400`, which is not recorded as claimed
- **WHEN** a later run resolves the same entry set and the provider now answers `201` with a matching glossary
- **THEN** the glossary is verified and used
- **AND** two creation requests are recorded across the two runs

### Requirement: Glossary operation attempts
Every glossary operation — lookup, entry retrieval and creation — SHALL have its own attempt with a persisted identity, and a creation's intent and unresolved claim SHALL be persisted before the external POST, atomically with that attempt's checkpoint. A crash after the POST but before the outcome SHALL leave the claim persisted, so resume reconciles by a lookup and never recreates.

#### Scenario: Creation claim persisted before the POST
- **GIVEN** a run about to create a DeepL glossary
- **WHEN** the creation begins
- **THEN** the claim and the attempt are committed before the first creation byte is sent

#### Scenario: Crash after POST, before outcome, never recreates
- **GIVEN** a process killed after the creation POST was sent and before its outcome was persisted
- **WHEN** a later run resolves the same entry set
- **THEN** no creation request is sent
- **AND** the claim is reconciled by a lookup under new permits
