# Spec Delta

## Purpose

Provides the persistent, scoped reservation ledger and usage accounting that let a run reserve a conservative estimate before each dispatch, reconcile reported usage after, hold unresolved charges, and never blindly retry an operation whose outcome is unknown.

## ADDED Requirements

### Requirement: Persistent reservation ledger
Reservations SHALL be persisted in the workspace, scoped to one plan ID and digest, one provider and one operation, in one currency, with a total amount and an unused amount. They SHALL survive a crash and be read consistently under the workspace lock. Amounts SHALL be exact decimal values; no floating point SHALL be used for money.

#### Scenario: Reservation survives a restart
- **GIVEN** a run that created a reservation of 0.100000 USD
- **WHEN** the process is restarted and the run resumes
- **THEN** the reservation still exists with its unused amount intact

### Requirement: Reserve before dispatch
A billable request SHALL reserve its conservative reservation estimate from the reservation atomically before any byte is sent. A reservation that cannot cover the estimate SHALL refuse the request with `RESERVATION_EXHAUSTED`, and the reservation SHALL be unchanged. Concurrent consumptions SHALL never take more than the unused amount in total.

#### Scenario: Reservation exhausted before dispatch
- **GIVEN** a reservation with 0.005000 USD unused and a request whose estimate is 0.007050 USD
- **WHEN** the run tries to dispatch it
- **THEN** no request is sent
- **AND** the reservation is unchanged and the work item records `RESERVATION_EXHAUSTED`

### Requirement: Usage event for every outcome
For every dispatched operation, the run SHALL record a usage event in a short transaction after the outcome, carrying the request ID, operation, provider, contract version, settings fingerprint, the reserved estimate, the provider-reported usage or `UNKNOWN`, the billing certainty, the outcome, the currency, and any provider request or trace IDs. The event SHALL be immutable and append-only.

#### Scenario: Usage event recorded with trace IDs
- **GIVEN** a DeepL response carrying `X-Trace-ID`
- **WHEN** the outcome is persisted
- **THEN** a usage event exists with the trace ID, the reserved estimate and the reported billed characters

### Requirement: Reconcile after dispatch
After each outcome the executor SHALL reconcile the reservation in one short transaction:
- `NOT_TRANSMITTED` SHALL release the full reserved amount;
- `USAGE_REPORTED` SHALL release the reserved amount minus the reported cost computed with the plan's pinned price, never below zero, recording any overage;
- `UNKNOWN` SHALL hold the reserved amount as an unresolved charge.

#### Scenario: Unused reservation released on a refusal
- **GIVEN** a request refused as `NOT_SENT` after reserving 0.007050 USD
- **WHEN** the outcome is reconciled
- **THEN** 0.007050 USD is released back to the reservation's unused amount

#### Scenario: Reported usage reconciled
- **GIVEN** a request reserved at 0.010000 USD whose reported usage computes to 0.006000 USD
- **WHEN** the outcome is reconciled
- **THEN** 0.004000 USD is released and the overage is zero

### Requirement: No blind retry of ambiguous operations
An operation whose billing certainty is `UNKNOWN` SHALL NOT be re-dispatched. `AMBIGUOUS` SHALL be reconciled by request ID first: the run records the provider request and trace IDs and, where the provider exposes them, re-checks the outcome. An outcome the provider cannot confirm SHALL stay unresolved and SHALL be reported to the owner with its IDs, never silently resent.

#### Scenario: Ambiguous translation held, not resent
- **GIVEN** a request that timed out after sending and ended `AMBIGUOUS`
- **WHEN** the run resumes
- **THEN** the request is not sent again
- **AND** the reserved amount stays held and the attempt is reported with its request and trace IDs

### Requirement: Unresolved charges block completion
A run with any unresolved charge SHALL NOT complete. The reserved amount of an unresolved charge SHALL remain held until the owner reconciles it, and the run SHALL report every unresolved charge with its request ID, provider trace IDs and reserved amount.

#### Scenario: Run reported unresolved
- **GIVEN** one `AMBIGUOUS` attempt whose outcome the provider cannot confirm
- **WHEN** the run finishes its other work
- **THEN** the run state is `UNRESOLVED` and reports the held reservation and its IDs

### Requirement: Reconciliation is idempotent
Reconciling an already-reconciled attempt SHALL change nothing: the reserved amount SHALL NOT be released twice and no second usage event SHALL be appended for the same outcome.

#### Scenario: Reconcile twice
- **GIVEN** an attempt already reconciled with 0.004000 USD released
- **WHEN** reconciliation runs again
- **THEN** the reservation and the usage events are unchanged

### Requirement: Reported usage is not a bill
Reported usage SHALL be recorded as provider-reported units and computed cost, labeled `USAGE_REPORTED`, and a reservation estimate SHALL be labeled `RESERVATION`. Neither SHALL be presented as a bill or a billing bound.

#### Scenario: Labels stated
- **WHEN** a run reports its accounting
- **THEN** reported usage is labeled `USAGE_REPORTED`
- **AND** reservation amounts are labeled `RESERVATION`, never a billing bound

### Requirement: Ledger integrity
Ledger rows SHALL be append-only and immutable. Reconciliation SHALL use exact decimal arithmetic with checked overflow. A workspace whose reservation or usage rows are inconsistent SHALL be rejected with exit code 3 and left unmodified.

#### Scenario: Corrupt ledger rejected
- **GIVEN** a workspace whose reservation unused amount exceeds its total amount
- **WHEN** any run command opens it
- **THEN** the process exits with code 3 and the workspace is unchanged
