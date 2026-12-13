# dispatch-authorization Specification

## Purpose
Ensures that no source text, glossary term or hint leaves the machine unless the recorded rights permit it, the owner explicitly opted in for that provider and plan, a credential is present and a budget reservation covers the request's conservative cost; every external transmission fails closed otherwise.

## ADDED Requirements

### Requirement: Permit required for every external transmission
An adapter SHALL send a translation request or a glossary upload only with a dispatch permit issued for exactly that request: the same request ID, provider, settings fingerprint and payload digest. A missing or mismatched permit SHALL give `NOT_SENT` with reason `NO_PERMIT`, and nothing SHALL be sent. The mock provider needs no permit because it sends nothing.

#### Scenario: Permit for another payload
- **GIVEN** a permit issued for a request whose payload digest differs from the request being sent
- **WHEN** the DeepL adapter is asked to send it
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `NO_PERMIT`

### Requirement: Rights checked at dispatch time
The gate SHALL refuse when the target snapshot's currently recorded external-processing right is not `PERMITTED`, when any item's remote translation is not `ELIGIBLE`, when any transmitted hint is no longer supported by active evidence or has supporting evidence that does not permit external processing, or when any transmitted glossary entry is no longer approved. Rights, evidence status and glossary status SHALL be read from the workspace at dispatch time, not taken from the plan.

#### Scenario: Snapshot with unknown rights
- **GIVEN** a stored plan for a snapshot whose external-processing right is `UNKNOWN`
- **WHEN** a permit is requested for any of its requests
- **THEN** it is refused with reason `EXTERNAL_PROCESSING_NOT_PERMITTED`

#### Scenario: Evidence rejected after planning
- **GIVEN** a stored plan whose transmitted hint is supported only by evidence that was rejected after planning
- **WHEN** a permit is requested for that item's request
- **THEN** it is refused with reason `HINT_EVIDENCE_NOT_ACTIVE`

#### Scenario: Glossary entry retired after planning
- **GIVEN** a stored plan whose item transmits a glossary entry that was retired after planning
- **WHEN** a permit is requested for that item's request
- **THEN** it is refused with reason `GLOSSARY_ENTRY_NOT_APPROVED`

### Requirement: Memory-only plans never dispatch
The gate SHALL refuse every request of a memory-only plan with reason `MEMORY_ONLY`.

#### Scenario: Memory-only plan
- **GIVEN** a stored memory-only plan for a snapshot that permits external processing
- **WHEN** a permit is requested
- **THEN** it is refused with reason `MEMORY_ONLY`

### Requirement: Explicit opt-in
The gate SHALL require an explicit opt-in that names the provider and the plan. An opt-in SHALL come only from an explicit command-line choice or an explicitly enabled test, never from a settings file, a default or an environment variable alone. Without it the gate SHALL refuse with reason `NO_OPT_IN`.

#### Scenario: Opt-in for another provider
- **GIVEN** an opt-in for `openai` and plan 4
- **WHEN** a permit is requested for a DeepL request of plan 4
- **THEN** it is refused with reason `NO_OPT_IN`

### Requirement: Credential present
The gate SHALL refuse with reason `NO_CREDENTIAL` when the provider's credential environment variable is missing or empty, without revealing any value.

#### Scenario: Missing key
- **GIVEN** an opt-in for DeepL and no `DEEPL_AUTH_KEY`
- **WHEN** a permit is requested
- **THEN** it is refused with reason `NO_CREDENTIAL`

### Requirement: Conservative request cost
Before a billable request, the gate SHALL compute its conservative cost from the plan's pinned estimate profile, in the role's currency, rounded up to scale 6:
- DeepL: the code points of the request's texts × the price per million
- OpenAI: the UTF-8 bytes of the request body plus the configured per-request overhead, × the input price per million, plus `max_output_tokens` × the output price per million

A missing price or assumption SHALL refuse with reason `COST_UNKNOWN`.

#### Scenario: OpenAI bound
- **GIVEN** an OpenAI request body of 3,000 UTF-8 bytes, a per-request overhead of 50 tokens, `max_output_tokens` 1,000, and prices 1.00 and 4.00 per million in `USD`
- **WHEN** its conservative cost is computed
- **THEN** it is `0.007050` USD

#### Scenario: No price
- **GIVEN** a plan pinned without a translation price
- **WHEN** a permit is requested for a billable request
- **THEN** it is refused with reason `COST_UNKNOWN`

### Requirement: Budget reservation covers the request
The gate SHALL issue a permit for a billable request only with a budget reservation in the price currency whose unused amount covers the conservative cost, and the permit SHALL consume that amount from the reservation. Otherwise it SHALL refuse with reason `NO_RESERVATION`, `CURRENCY_MISMATCH` or `RESERVATION_EXHAUSTED`. A glossary upload is not billable and needs no reservation.

#### Scenario: Reservation too small
- **GIVEN** a reservation with 0.005000 USD unused and a request whose conservative cost is 0.007050 USD
- **WHEN** a permit is requested
- **THEN** it is refused with reason `RESERVATION_EXHAUSTED`
- **AND** the reservation is unchanged

#### Scenario: Two requests share a reservation
- **GIVEN** a reservation of 0.010000 USD and two requests of 0.004000 USD each
- **WHEN** permits are requested for both
- **THEN** both are issued and 0.002000 USD stays unused

### Requirement: Every refusal is reported
A refused permit SHALL report every failing condition, not only the first, so the owner can fix them together. No refusal SHALL change recorded rights, the plan or the reservation.

#### Scenario: Several conditions fail
- **GIVEN** a snapshot with unknown rights, no opt-in and no credential
- **WHEN** a permit is requested
- **THEN** the refusal lists `EXTERNAL_PROCESSING_NOT_PERMITTED`, `NO_OPT_IN` and `NO_CREDENTIAL`
