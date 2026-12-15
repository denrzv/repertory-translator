# Spec Delta

## MODIFIED Requirements

### Requirement: Payload provenance
The gate SHALL NOT authorize a payload supplied by the caller. It SHALL take the request from the immutable execution context built once from the stored plan's `PROVIDER` items, prepare it with the provider's deterministic `prepare` and issue the permit for the bytes it prepared itself. When the caller also presents a prepared request, its payload digest SHALL equal the gate's; otherwise the gate SHALL refuse with reason `PAYLOAD_PROVENANCE_MISMATCH`.

#### Scenario: Arbitrary payload under a valid plan
- **GIVEN** a valid, permitted, opted-in plan 4 and a prepared request whose body was edited to contain text that is not in plan 4
- **WHEN** a permit is requested for it with plan 4's context
- **THEN** it is refused with reason `PAYLOAD_PROVENANCE_MISMATCH`
- **AND** no reservation amount is consumed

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

## ADDED Requirements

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
