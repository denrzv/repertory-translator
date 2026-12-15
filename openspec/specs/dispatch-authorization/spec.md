# dispatch-authorization Specification

## Purpose
Ensures that no source text, glossary term or hint leaves the machine unless the recorded rights permit it, the owner explicitly opted in for that provider, plan and operation, a credential is present, the pinned price matches the provider actually used and a scoped budget reservation covers the request's conservative reservation estimate. Every external HTTP operation needs a single-use permit bound to a payload the gate itself derived from the stored plan. Every external transmission fails closed otherwise.

## Requirements

### Requirement: Permit required for every external operation
Every external HTTP operation SHALL require a dispatch permit issued by the gate for exactly that operation. The operations are `TRANSLATE`, `GLOSSARY_LOOKUP` (listing glossaries), `GLOSSARY_ENTRIES` (retrieving one glossary's entries) and `GLOSSARY_CREATE`. Without a permit the outcome SHALL be `NOT_SENT` with reason `NO_PERMIT`, and nothing SHALL be sent. The mock provider needs no permit because it sends nothing.

#### Scenario: No permit
- **GIVEN** a prepared DeepL translation request and no permit
- **WHEN** it is dispatched
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `NO_PERMIT`

#### Scenario: Lookup permit used for creation
- **GIVEN** a permit issued for operation `GLOSSARY_LOOKUP`
- **WHEN** it is presented for a `GLOSSARY_CREATE` request
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `PERMIT_BINDING_MISMATCH`

### Requirement: Payload provenance
The gate SHALL NOT authorize a payload supplied by the caller. It SHALL take the request from the immutable execution context built once from the stored plan's `PROVIDER` items, prepare it with the provider's deterministic `prepare` and issue the permit for the bytes it prepared itself. When the caller also presents a prepared request, its payload digest SHALL equal the gate's; otherwise the gate SHALL refuse with reason `PAYLOAD_PROVENANCE_MISMATCH`.

#### Scenario: Arbitrary payload under a valid plan
- **GIVEN** a valid, permitted, opted-in plan 4 and a prepared request whose body was edited to contain text that is not in plan 4
- **WHEN** a permit is requested for it with plan 4's context
- **THEN** it is refused with reason `PAYLOAD_PROVENANCE_MISMATCH`
- **AND** no reservation amount is consumed

### Requirement: Plan and request identity
An authorization request SHALL name the plan ID, the expected plan digest, the provider, the operation, the request ID and the settings. A plan whose stored digest differs from the expected digest SHALL be refused with reason `PLAN_DIGEST_MISMATCH`. A request ID that the rebuilt plan does not produce under those settings SHALL be refused with reason `UNKNOWN_REQUEST`.

#### Scenario: Request ID from another plan
- **GIVEN** a request ID built from plan 5
- **WHEN** a permit is requested for it under plan 4
- **THEN** it is refused with reason `UNKNOWN_REQUEST`

#### Scenario: Stale plan digest
- **GIVEN** an authorization request that expects a plan digest other than plan 4's stored digest
- **WHEN** a permit is requested
- **THEN** it is refused with reason `PLAN_DIGEST_MISMATCH`

### Requirement: Permit binding
A permit SHALL bind the plan ID and digest, the snapshot ID, the operation, the provider, the destination (scheme, host, port and path), the settings fingerprint, the request ID, the exact payload digest, the reservation ID and consumed amount, and its expiry. Before transmission, the dispatched request SHALL match every bound value, recomputing the payload digest from the bytes to be sent. Any difference SHALL give `NOT_SENT` with reason `PERMIT_BINDING_MISMATCH`.

#### Scenario: Permit for another payload
- **GIVEN** a permit issued for a request whose payload digest differs from the request being sent
- **WHEN** the DeepL adapter is asked to send it
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `PERMIT_BINDING_MISMATCH`

#### Scenario: Permit for another destination
- **GIVEN** a permit bound to `https://api.deepl.com/v2/translate`
- **WHEN** it is presented for a request to `https://api-free.deepl.com/v2/translate`
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `PERMIT_BINDING_MISMATCH`

#### Scenario: Permit under other settings
- **GIVEN** a permit bound to settings fingerprint A
- **WHEN** the request is sent with settings whose fingerprint is B
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `PERMIT_BINDING_MISMATCH`

### Requirement: Immutable prepared requests
A prepared request SHALL be immutable. Its body bytes SHALL be copied on construction and every accessor SHALL return a copy or a read-only view, so that changing an array passed in or returned never changes the bytes the permit covers.

#### Scenario: Caller mutates the body array
- **GIVEN** a prepared request built from a byte array
- **WHEN** the caller changes that array, and changes the array returned by the body accessor
- **THEN** the prepared request's payload digest and the bytes sent are unchanged

### Requirement: Single-use permits
A permit SHALL be consumed atomically before any byte is transmitted, whatever the outcome. Presenting a consumed permit again SHALL give `NOT_SENT` with reason `PERMIT_ALREADY_USED` and SHALL send nothing, also after an `AMBIGUOUS` outcome. When several threads present the same permit at the same time, exactly one SHALL proceed. Single use SHALL also hold across restarts, per attempt not per request: a recorded attempt SHALL NOT be re-dispatched, and a retry SHALL create a new attempt.

#### Scenario: Sequential replay
- **GIVEN** a permit already used for a request that ended `REJECTED`
- **WHEN** the same permit is presented again
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `PERMIT_ALREADY_USED`

#### Scenario: Replay after an ambiguous outcome
- **GIVEN** a permit used for a request that timed out after sending and ended `AMBIGUOUS`
- **WHEN** the same permit is presented again
- **THEN** the stub records exactly one request in total
- **AND** the second outcome is `NOT_SENT` with reason `PERMIT_ALREADY_USED`

#### Scenario: Concurrent replay
- **GIVEN** one permit presented by 16 threads at the same time
- **WHEN** all of them dispatch
- **THEN** the stub records exactly one request
- **AND** 15 outcomes are `NOT_SENT` with reason `PERMIT_ALREADY_USED`

### Requirement: One transmission per consumed permit
A consumed permit SHALL authorize at most one transmission attempt. The adapter SHALL claim it atomically at the final transmission boundary, after checking the permit binding and before reading the credential. A consumed permit presented again to an adapter, sequentially, concurrently or after an `AMBIGUOUS` outcome, SHALL give `NOT_SENT` with reason `PERMIT_ALREADY_USED` without an HTTP exchange.

#### Scenario: Consumed permit replayed directly against the adapter
- **GIVEN** a permit consumed through the registry and used for one request sent directly to the DeepL adapter
- **WHEN** the same consumed permit is presented to the adapter again, after a success or after an `AMBIGUOUS` outcome
- **THEN** the stub records exactly one request in total
- **AND** the second outcome is `NOT_SENT` with reason `PERMIT_ALREADY_USED`

#### Scenario: Concurrent direct replay of a consumed permit
- **GIVEN** one consumed permit presented directly to the adapter by 16 threads at the same time
- **WHEN** all of them send
- **THEN** the stub records exactly one request
- **AND** 15 outcomes are `NOT_SENT` with reason `PERMIT_ALREADY_USED`

### Requirement: Permit freshness and send-time revalidation
A permit SHALL expire after the pinned time-to-live, at most 300 seconds. After consuming the permit and before reading a credential, dispatch SHALL reject an expired permit with `PERMIT_EXPIRED`, then re-evaluate the rights, eligibility, evidence, glossary approval, opt-in and credential conditions against the current workspace. A failing condition SHALL give `NOT_SENT` with reason `AUTHORIZATION_STALE` and the failing conditions. An expired or stale permit stays consumed.

#### Scenario: Expired permit
- **GIVEN** a permit with a time-to-live of 60 seconds and a clock advanced by 61 seconds
- **WHEN** it is presented
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `PERMIT_EXPIRED`

#### Scenario: Rights withdrawn between authorization and send
- **GIVEN** a permit issued while the snapshot's external-processing right was `PERMITTED`
- **AND** the right recorded as `DENIED` before the permit is presented
- **WHEN** the permit is presented
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `AUTHORIZATION_STALE` listing `EXTERNAL_PROCESSING_NOT_PERMITTED`

### Requirement: Rights checked at dispatch time
The gate SHALL refuse when the snapshot's currently recorded external-processing right is not `PERMITTED`, when any item's remote translation is not `ELIGIBLE`, when any transmitted hint is no longer supported by active evidence or has supporting evidence that does not permit external processing, or when any transmitted glossary entry is no longer approved. Rights, evidence and glossary status SHALL be read from the workspace at dispatch time, not taken from the plan.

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
The gate SHALL require an explicit opt-in that names the provider, the plan ID and digest, and the operations it allows. `GLOSSARY_CREATE` SHALL be allowed only when the opt-in names it; no other operation implies it. An opt-in SHALL come only from an explicit command-line choice or an explicitly enabled test, never from a settings file, a default or an environment variable alone. Without a matching opt-in the gate SHALL refuse with reason `NO_OPT_IN`.

#### Scenario: Opt-in for another provider
- **GIVEN** an opt-in for `openai` and plan 4
- **WHEN** a permit is requested for a DeepL request of plan 4
- **THEN** it is refused with reason `NO_OPT_IN`

#### Scenario: Creation not opted in
- **GIVEN** an opt-in for DeepL, plan 4 and operations `TRANSLATE`, `GLOSSARY_LOOKUP` and `GLOSSARY_ENTRIES`
- **WHEN** a permit is requested for a `GLOSSARY_CREATE` request of plan 4
- **THEN** it is refused with reason `NO_OPT_IN`

### Requirement: Credential present
The gate SHALL refuse with reason `NO_CREDENTIAL` when the provider's credential environment variable is missing or empty, without revealing any value.

#### Scenario: Missing key
- **GIVEN** an opt-in for DeepL and no `DEEPL_AUTH_KEY`
- **WHEN** a permit is requested
- **THEN** it is refused with reason `NO_CREDENTIAL`

### Requirement: Price role matches the provider
For a billable request, the plan's pinned translation price role SHALL match the request: the role's provider SHALL equal the provider name, its model SHALL equal the OpenAI model or the DeepL model type in the settings, its billing unit SHALL be `CHARACTER` for DeepL and `TOKEN` for OpenAI, and for OpenAI the settings' service tier SHALL be `default`, the only tier M4 sends. Otherwise the gate SHALL refuse with reason `PRICE_PROFILE_MISMATCH`, naming the mismatching field.

#### Scenario: Character price for OpenAI
- **GIVEN** a plan whose translation role is `CHARACTER`-priced for provider `example-mt`
- **WHEN** a permit is requested for an OpenAI request
- **THEN** it is refused with reason `PRICE_PROFILE_MISMATCH` naming the provider and the unit

#### Scenario: Price for another model
- **GIVEN** a `TOKEN`-priced role for provider `openai` and model `example-model-a`, and OpenAI settings with model `example-model-b`
- **WHEN** a permit is requested
- **THEN** it is refused with reason `PRICE_PROFILE_MISMATCH` naming the model

### Requirement: Conservative reservation estimate
Before a billable request, the gate SHALL compute a conservative reservation estimate from the plan's pinned price role, in the role's currency, with checked arithmetic, rounded up to scale 6:
- DeepL: the code points of the request's texts × the price per million
- OpenAI: (body UTF-8 bytes + configured overhead tokens) × the input price per million, plus `max_output_tokens` × the output price per million

A missing price or assumption SHALL refuse with reason `COST_UNKNOWN`.

#### Scenario: OpenAI estimate
- **GIVEN** an OpenAI request body of 3,000 UTF-8 bytes, a per-request overhead of 50 tokens, `max_output_tokens` 1,000, and prices 1.00 and 4.00 per million in `USD`
- **WHEN** its conservative reservation estimate is computed
- **THEN** it is `0.007050` USD

### Requirement: Checked estimate arithmetic
The reservation estimate SHALL use checked arithmetic. An overflow SHALL refuse with reason `COST_OVERFLOW` and consume nothing.

#### Scenario: Overflowing estimate
- **GIVEN** a price per million and a body size whose product overflows the checked arithmetic
- **WHEN** a permit is requested
- **THEN** it is refused with reason `COST_OVERFLOW`
- **AND** the reservation is unchanged

### Requirement: Estimate is not a billing bound
The reservation estimate SHALL be reported as a reservation amount, not a guaranteed billing bound, together with its assumptions: at most one input token per body byte, the configured overhead, `max_output_tokens` bounding visible and reasoning output together, and the standard service tier at the uncached input price.

#### Scenario: Assumptions stated
- **WHEN** an OpenAI reservation estimate is reported
- **THEN** it is labeled a reservation estimate, not a billing bound
- **AND** its assumptions name the byte-per-token assumption, the overhead, the output cap including reasoning tokens and the standard tier

#### Scenario: No price
- **GIVEN** a plan pinned without a translation price
- **WHEN** a permit is requested for a billable request
- **THEN** it is refused with reason `COST_UNKNOWN`

### Requirement: Scoped, atomic budget reservation
A reservation SHALL be scoped to one plan ID and digest, one provider and the `TRANSLATE` operation, in one currency. A billable permit SHALL be issued only when a reservation with that scope atomically consumes the estimate from its unused amount. Another scope SHALL be refused with reason `RESERVATION_SCOPE_MISMATCH`; otherwise the refusal SHALL be `NO_RESERVATION`, `CURRENCY_MISMATCH` or `RESERVATION_EXHAUSTED`. Concurrent consumptions SHALL never take more than the reserved amount in total.

#### Scenario: Reservation too small
- **GIVEN** a reservation with 0.005000 USD unused and a request whose conservative reservation estimate is 0.007050 USD
- **WHEN** a permit is requested
- **THEN** it is refused with reason `RESERVATION_EXHAUSTED`
- **AND** the reservation is unchanged

#### Scenario: Two requests share a reservation
- **GIVEN** a reservation of 0.010000 USD and two requests of 0.004000 USD each
- **WHEN** permits are requested for both
- **THEN** both are issued and 0.002000 USD stays unused

#### Scenario: Reservation for another provider
- **GIVEN** a reservation scoped to plan 4 and `openai`
- **WHEN** a permit is requested for a DeepL request of plan 4
- **THEN** it is refused with reason `RESERVATION_SCOPE_MISMATCH`
- **AND** the reservation is unchanged

#### Scenario: Concurrent consumption
- **GIVEN** a reservation of 0.010000 USD and 8 threads each requesting a permit for a different request of 0.004000 USD
- **WHEN** they run at the same time
- **THEN** exactly 2 permits are issued and 0.002000 USD stays unused
- **AND** the other 6 are refused with reason `RESERVATION_EXHAUSTED`

### Requirement: Glossary operations are counted, not reserved
Glossary lookups, entry retrievals and creations SHALL need no reservation, because DeepL's documentation prices none of them. Each SHALL still need its own permit and SHALL be counted in the outcome.

#### Scenario: Lookup without reservation
- **GIVEN** a permitted, opted-in DeepL plan with no reservation
- **WHEN** a `GLOSSARY_LOOKUP` permit is requested
- **THEN** it is issued
- **AND** the lookup is counted in the outcome

### Requirement: Every refusal is reported
A refused permit SHALL report every failing condition, not only the first, so the owner can fix them together. The reservation SHALL be consumed only after every other condition passes. No refusal SHALL change recorded rights, the plan or the reservation.

#### Scenario: Several conditions fail
- **GIVEN** a snapshot with unknown rights, no opt-in and no credential
- **WHEN** a permit is requested
- **THEN** the refusal lists `EXTERNAL_PROCESSING_NOT_PERMITTED`, `NO_OPT_IN` and `NO_CREDENTIAL`

### Requirement: Targeted current authorization
The gate SHALL evaluate current rights, evidence activity and glossary approval only for the items, transmitted hints and transmitted glossary entries of the request being authorized, from the immutable execution context, not the whole plan. It SHALL read only that request's plan items, referenced active glossary entries and relevant evidence. Another request's change SHALL NOT block this one; a change affecting this request SHALL refuse it with the same reasons.

#### Scenario: A stale hint in another request does not block
- **GIVEN** a plan with two requests, where only request B transmits a hint whose evidence was rejected after the context was built
- **WHEN** a permit is requested for request A
- **THEN** request A is authorized normally
- **AND** no hint of request B is re-evaluated

#### Scenario: A stale hint in this request blocks
- **GIVEN** a request whose transmitted hint is supported only by evidence rejected after the context was built
- **WHEN** a permit is requested for it
- **THEN** it is refused with reason `HINT_EVIDENCE_NOT_ACTIVE`

#### Scenario: Unrequested plan items and glossary history are not read
- **GIVEN** a published plan with many items and many approved or retired glossary entries
- **WHEN** one request is authorized
- **THEN** storage reads only the plan items and glossary entry IDs referenced by that request
- **AND** other plan items and unreferenced glossary entries are not loaded
