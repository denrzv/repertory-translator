# budget-accounting Specification

## Purpose

Provides the persistent, scoped reservation ledger and usage accounting that let a run reserve a conservative estimate before each dispatch, settle reported usage after, hold unresolved charges, let the owner reconcile them, and never blindly retry an operation whose outcome is unknown.

## Requirements

### Requirement: Persistent reservation ledger
Reservations SHALL be persisted in the workspace, scoped to one plan ID and digest, one provider and one operation, in one currency. They SHALL survive a crash and be read consistently under the workspace lock. Amounts SHALL be exact decimal values; no floating point SHALL be used for money.

#### Scenario: Reservation survives a restart
- **GIVEN** a run that created a reservation of 0.100000 USD
- **WHEN** the process is restarted and the run resumes
- **THEN** the reservation still exists with its balances intact

### Requirement: Ledger balances without double counting
A reservation SHALL expose four balances — `available`, `outstanding`, `settled` and `unresolved` — related by `available = budget − settled − outstanding − unresolved`. `outstanding`, `settled` and `unresolved` SHALL be non-negative; `available` MAY become negative when settled cost exceeds the seeded budget. All four amounts SHALL share one currency and be exact scale-6 values within signed 64-bit minor units.

#### Scenario: Balances reconcile to the budget
- **GIVEN** a reservation of 0.100000 USD with 0.020000 settled, 0.010000 outstanding and 0.005000 unresolved
- **WHEN** the reservation is reported
- **THEN** `available` is 0.065000
- **AND** `available` equals the budget minus the other three balances

#### Scenario: Overages drive available negative
- **GIVEN** a reservation whose settled, outstanding and unresolved amounts exceed the seeded budget by 0.003000 USD
- **WHEN** the reservation is reported
- **THEN** `available` is −0.003000
- **AND** no settled cost is truncated

#### Scenario: Mixed currencies or out-of-range amounts are rejected
- **GIVEN** balances in two currencies, or a monetary amount whose scale-6 minor units exceed signed 64-bit range
- **WHEN** a reservation or accounting record is created
- **THEN** it is rejected and no value is stored

### Requirement: Reserve before dispatch
A billable request SHALL reserve its conservative reservation estimate atomically before any byte is sent, in the same transaction as its attempt checkpoint. A reservation with `available` less than the estimate SHALL refuse the request with `RESERVATION_EXHAUSTED`, and the reservation SHALL be unchanged. Concurrent consumptions SHALL never reserve more than `available` in total.

#### Scenario: Reservation exhausted before dispatch
- **GIVEN** a reservation with 0.005000 USD available and a request whose estimate is 0.007050 USD
- **WHEN** the run tries to dispatch it
- **THEN** no request is sent
- **AND** the reservation is unchanged and the work item records `RESERVATION_EXHAUSTED`

### Requirement: Cost from provider usage
The settled cost of a usage-reporting outcome SHALL be computed only from the provider's reported usage fields. DeepL uses billed characters at the `CHARACTER` price; OpenAI uses input and output tokens at the `TOKEN` prices, with cached tokens priced as input. The cost SHALL be a conservative pinned-profile estimate, never a bill. Missing or invalid usage fields SHALL make the cost `UNKNOWN`, never zero.

#### Scenario: OpenAI cached tokens priced as input
- **GIVEN** an OpenAI outcome reporting 1,000 input tokens of which 300 are cached, and 200 output tokens
- **WHEN** its cost is computed
- **THEN** 1,000 tokens are priced at the input price and 200 at the output price
- **AND** the 300 cached tokens are preserved separately

#### Scenario: Missing usage is not zero
- **GIVEN** a DeepL response whose `billed_characters` is absent
- **WHEN** its cost is computed
- **THEN** the cost is `UNKNOWN`
- **AND** the reservation is held, not settled at zero

### Requirement: Pinned pricing and outcome provenance
Settlement SHALL use only the pricing role pinned in the published plan's stored profile, bound to the run's persisted profile digest and provider settings model; caller-supplied rates SHALL NOT affect settlement. Before any mutation, the outcome's provider, request ID, contract version and settings fingerprint SHALL match the persisted run/attempt binding. A mismatch SHALL be refused without releasing or settling funds or appending events.

#### Scenario: Outcome provenance mismatch is refused
- **GIVEN** an attempt bound to a persisted run and plan
- **WHEN** an outcome has a different provider, request ID, contract version or settings fingerprint
- **THEN** reconciliation is refused before any release, settlement, usage event or accounting event

#### Scenario: Mismatching pinned pricing is refused
- **GIVEN** a billable attempt whose plan profile, run profile digest or settings model does not match the pinned pricing binding
- **WHEN** the outcome is reconciled
- **THEN** reconciliation is refused and no funds are released or settled at the supplied or mismatched price

### Requirement: Usage and accounting events
For every dispatched operation the run SHALL record an immutable usage event after the outcome, carrying the request ID, operation, provider, contract version, settings fingerprint, the reserved estimate, the provider-reported usage or `UNKNOWN`, the billing certainty, the outcome, the currency, and any provider request or trace IDs.

#### Scenario: Usage event recorded with trace IDs
- **GIVEN** a DeepL response carrying `X-Trace-ID`
- **WHEN** the outcome is persisted
- **THEN** a usage event exists with the trace ID, the reserved estimate and the reported billed characters

### Requirement: Reconcile after dispatch
After each outcome the executor SHALL reconcile the reservation in the post-response transaction:
- `NOT_TRANSMITTED` SHALL release the full reserve to `available`;
- `USAGE_REPORTED` SHALL settle the reported cost and release the reserve minus that cost to `available`;
- `UNKNOWN` SHALL move the reserve to `unresolved`.

#### Scenario: Unused reservation released on a refusal
- **GIVEN** a request refused as `NOT_SENT` after reserving 0.007050 USD
- **WHEN** the outcome is reconciled
- **THEN** 0.007050 USD is released back to `available`

#### Scenario: Reported usage reconciled
- **GIVEN** a request reserved at 0.010000 USD whose reported usage computes to 0.006000 USD
- **WHEN** the outcome is reconciled
- **THEN** 0.006000 USD is settled and 0.004000 USD is released to `available`

### Requirement: Overages reduce available budget
When a settled cost exceeds its reserve, the excess SHALL reduce `available`, which MAY become negative; the full settled cost SHALL always be recorded, never truncated. A billable dispatch SHALL be refused with `RESERVATION_EXHAUSTED` whenever `available` is less than the request's estimate.

#### Scenario: Overage drives available negative and blocks dispatch
- **GIVEN** a reservation with 0.001000 USD available whose next reported cost exceeds its reserve by 0.001500 USD
- **WHEN** the outcome is reconciled
- **THEN** `available` is −0.000500 and the full settled cost is recorded
- **AND** a further dispatch is refused with `RESERVATION_EXHAUSTED`

#### Scenario: A later release restores available
- **GIVEN** the reservation above with `available` −0.000500 and a held charge of 0.002000 USD
- **WHEN** the owner releases the held charge
- **THEN** `available` becomes 0.001500 and dispatch may resume

### Requirement: Immutable events, projected balances
Accounting changes SHALL be recorded as immutable append-only events. The four balances SHALL be a transactional materialized projection updated in the same caller-owned transaction as each event append. Reconciling an already-reconciled attempt SHALL change nothing: no amount moves twice and no second event is appended.

#### Scenario: Reconcile twice
- **GIVEN** an attempt already reconciled with 0.004000 USD released
- **WHEN** reconciliation runs again
- **THEN** the balances and the events are unchanged

### Requirement: Bounded ledger reads and recovery replay
Financial mutations SHALL read the bounded balance projection and indexed attempt-scoped events, never replaying the reservation's full history per operation. Full replay and projection-integrity validation SHALL be available at a recovery or audit boundary and SHALL reject or rebuild a projection that disagrees with the immutable events.

#### Scenario: Projection mismatch is rejected and rebuildable
- **GIVEN** a materialized balance projection that differs from the immutable accounting events
- **WHEN** the recovery or audit boundary verifies the projection
- **THEN** the mismatch is rejected
- **AND** replaying the events rebuilds the exact balances

#### Scenario: Historical events do not grow mutation cost quadratically
- **GIVEN** one reservation with a long history of processed attempts
- **WHEN** another attempt reserves and settles
- **THEN** the financial operations read only the projection and that attempt's indexed events
- **AND** the rows processed from historical accounting events remain bounded per operation

### Requirement: No blind retry of ambiguous operations
An `AMBIGUOUS` operation SHALL NOT be re-dispatched. The run SHALL record the provider request and trace IDs, hold the reserve, mark the attempt and work item `UNRESOLVED`, and report them to the owner. M5 Lite SHALL NOT automatically re-check or resend an ambiguous operation; an outcome the provider cannot confirm SHALL stay unresolved until owner reconciliation, never silently resent. Trace IDs SHALL NOT be assumed to make a result retrievable.

#### Scenario: Ambiguous translation held, not resent
- **GIVEN** a request that timed out after sending and ended `AMBIGUOUS`
- **WHEN** the run resumes
- **THEN** the request is not sent again
- **AND** the reserved amount stays held and the attempt is reported with its request and trace IDs

### Requirement: Consistent outcome replay
Identical usage outcome replay SHALL return the recorded usage event and original outcome result and change no accounting state, candidate, selection or later owner reconciliation. Conflicting repeated outcomes in outcome, usage, billing certainty, trace identifiers or pricing SHALL be refused without financial changes. Original outcome accounting SHALL remain separate from later owner reconciliation and SHALL preserve the run state derived from it.

#### Scenario: Identical replay returns the persisted result
- **GIVEN** an outcome already reconciled, optionally after an owner decision on its held charge
- **WHEN** the same outcome is reconciled again
- **THEN** the recorded usage event, original outcome action and persisted cost are returned
- **AND** no usage or accounting event, candidate or selection is appended or changed

#### Scenario: Conflicting repeated outcome refused
- **GIVEN** an attempt with a recorded usage outcome
- **WHEN** reconciliation is repeated with different outcome, usage, billing certainty, trace or pricing input
- **THEN** the replay is refused and balances, usage events and accounting events are unchanged

### Requirement: Owner reconciliation of unresolved charges
Owner settlement or release SHALL validate the attempt, amount, currency and nonblank reason, apply once and refuse conflicting repeats. In one transaction it SHALL update the ledger and run state, mark only an `UNRESOLVED` attempt and work item `FAILED`, and preserve existing successes, candidates, terminal failures and original reasons. It SHALL NOT create or modify a translation.

#### Scenario: Owner settles an unresolved charge
- **GIVEN** an unresolved charge of 0.010000 USD
- **WHEN** the owner reconciles it as settled with a reason
- **THEN** 0.010000 USD moves from `unresolved` to `settled`
- **AND** the decision, amount and reason are recorded and the accounting is idempotent

#### Scenario: Owner settles below the held amount
- **GIVEN** an unresolved charge of 0.010000 USD settled at 0.006000 USD
- **WHEN** the owner reconciles it
- **THEN** 0.006000 USD moves to `settled` and 0.004000 USD is released to `available`

#### Scenario: Owner settles above the held amount
- **GIVEN** an unresolved charge of 0.010000 USD settled at 0.012000 USD
- **WHEN** the owner reconciles it
- **THEN** the 0.002000 USD overage reduces `available`

#### Scenario: Conflicting repeated decision refused
- **GIVEN** an unresolved attempt already settled
- **WHEN** the owner reconciles it again with a different decision
- **THEN** the command is refused and no accounting changes

#### Scenario: Owner releases a hold on a successful result
- **GIVEN** a `SUCCEEDED` attempt and work item with an immutable candidate whose charge is held because billed usage was missing
- **WHEN** the owner reconciles it as released
- **THEN** the charge leaves `unresolved` and the attempt, work item and candidate are unchanged
- **AND** the run becomes `COMPLETED` when every item is terminal and no other hold remains

#### Scenario: Owner settles a terminal failure without changing it
- **GIVEN** a `FAILED` attempt and work item with its original failure kind and reason and an unknown-cost hold
- **WHEN** the owner reconciles it as settled
- **THEN** the settled amount is recorded and the attempt and work item remain `FAILED` with the original failure kind and reason
- **AND** no candidate is created and the run becomes `COMPLETED` when every item is terminal and no other hold remains

### Requirement: Unresolved charges block completion
A run with any outstanding hold SHALL NOT complete, even when its work item and attempt are `SUCCEEDED` or `FAILED` and even when the held amount is zero. The held amount SHALL remain in `unresolved` until the owner reconciles it, and the run SHALL report every unresolved charge with its request ID, provider trace IDs and amount.

#### Scenario: Run reported unresolved
- **GIVEN** one `AMBIGUOUS` attempt whose outcome the provider cannot confirm
- **WHEN** the run finishes its other work
- **THEN** the run state is `UNRESOLVED` and reports the held reservation and its IDs

#### Scenario: Zero-amount hold still blocks completion
- **GIVEN** a successful translation with missing billed usage under a zero price
- **WHEN** the run finishes its other work
- **THEN** the attempt and work item are `SUCCEEDED`, the candidate is preserved and the held charge amount is zero
- **AND** the run stays `UNRESOLVED` with the unresolved charge reported until the owner reconciles it

### Requirement: Reported usage is not a bill
Reported usage SHALL be recorded as provider-reported units and a conservative pinned-profile cost estimate, labeled `USAGE_REPORTED`, and a reservation estimate SHALL be labeled `RESERVATION`. Neither SHALL be presented as a bill or a billing bound.

#### Scenario: Labels stated
- **WHEN** a run reports its accounting
- **THEN** reported usage is labeled `USAGE_REPORTED`
- **AND** reservation amounts are labeled `RESERVATION`, never a billing bound

### Requirement: Ledger integrity
Accounting events SHALL be append-only and immutable. Reconciliation SHALL use exact decimal arithmetic with checked overflow. A workspace with a negative `outstanding`, `settled` or `unresolved`, or whose `available` does not equal `budget − settled − outstanding − unresolved`, SHALL be rejected with exit code 3 and left unmodified.

#### Scenario: Corrupt ledger rejected
- **GIVEN** a workspace whose `available` does not equal its budget minus the other three balances
- **WHEN** any run command opens it
- **THEN** the process exits with code 3 and the workspace is unchanged
