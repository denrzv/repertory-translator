# Spec Delta

## Purpose

Provides the persistent, scoped reservation ledger and usage accounting that let a run reserve a conservative estimate before each dispatch, settle reported usage after, hold unresolved charges, let the owner reconcile them, and never blindly retry an operation whose outcome is unknown.

## ADDED Requirements

### Requirement: Persistent reservation ledger
Reservations SHALL be persisted in the workspace, scoped to one plan ID and digest, one provider and one operation, in one currency. They SHALL survive a crash and be read consistently under the workspace lock. Amounts SHALL be exact decimal values; no floating point SHALL be used for money.

#### Scenario: Reservation survives a restart
- **GIVEN** a run that created a reservation of 0.100000 USD
- **WHEN** the process is restarted and the run resumes
- **THEN** the reservation still exists with its balances intact

### Requirement: Ledger balances without double counting
A reservation SHALL expose four non-negative balances — `available`, `outstanding`, `settled` and `unresolved` — where `available` is the amount not yet reserved, `outstanding` is reserved for in-flight or not-yet-reconciled operations, `settled` is irrevocably consumed, and `unresolved` is held for the owner. Their sum SHALL always equal the reservation amount; a change SHALL move an amount between exactly two of them.

#### Scenario: Balances reconcile to the total
- **GIVEN** a reservation of 0.100000 USD with 0.020000 settled, 0.010000 outstanding and 0.005000 unresolved
- **WHEN** the reservation is reported
- **THEN** `available` is 0.065000
- **AND** the four balances sum to 0.100000

### Requirement: Reserve before dispatch
A billable request SHALL reserve its conservative reservation estimate atomically before any byte is sent, in the same transaction as its attempt checkpoint. A reservation that cannot cover the estimate SHALL refuse the request with `RESERVATION_EXHAUSTED`, and the reservation SHALL be unchanged. Concurrent consumptions SHALL never take more than `available` in total.

#### Scenario: Reservation exhausted before dispatch
- **GIVEN** a reservation with 0.005000 USD available and a request whose estimate is 0.007050 USD
- **WHEN** the run tries to dispatch it
- **THEN** no request is sent
- **AND** the reservation is unchanged and the work item records `RESERVATION_EXHAUSTED`

### Requirement: Cost from provider usage
The settled cost of a usage-reporting outcome SHALL be computed only from the provider's reported usage fields: DeepL billed characters at the pinned `CHARACTER` price, and OpenAI input, cached-input and output tokens (reasoning included, never double-counted) at the pinned `TOKEN` prices. A missing or invalid usage field SHALL make the cost `UNKNOWN`, never zero.

#### Scenario: Missing usage is not zero
- **GIVEN** a DeepL response whose `billed_characters` is absent
- **WHEN** its cost is computed
- **THEN** the cost is `UNKNOWN`
- **AND** the reservation is held, not settled at zero

### Requirement: Usage and accounting events
For every dispatched operation the run SHALL record an immutable usage event after the outcome, carrying the request ID, operation, provider, contract version, settings fingerprint, the reserved estimate, the provider-reported usage or `UNKNOWN`, the billing certainty, the outcome, the currency, and any provider request or trace IDs.

#### Scenario: Usage event recorded with trace IDs
- **GIVEN** a DeepL response carrying `X-Trace-ID`
- **WHEN** the outcome is persisted
- **THEN** a usage event exists with the trace ID, the reserved estimate and the reported billed characters

### Requirement: Reconcile after dispatch
After each outcome the executor SHALL reconcile the reservation in the post-response transaction:
- `NOT_TRANSMITTED` SHALL release the full reserved amount to `available`;
- `USAGE_REPORTED` SHALL settle the reported cost and release the reserve minus that cost to `available`;
- `UNKNOWN` SHALL move the reserved amount to `unresolved`.

#### Scenario: Unused reservation released on a refusal
- **GIVEN** a request refused as `NOT_SENT` after reserving 0.007050 USD
- **WHEN** the outcome is reconciled
- **THEN** 0.007050 USD is released back to `available`

#### Scenario: Reported usage reconciled
- **GIVEN** a request reserved at 0.010000 USD whose reported usage computes to 0.006000 USD
- **WHEN** the outcome is reconciled
- **THEN** 0.006000 USD is settled and 0.004000 USD is released to `available`

### Requirement: Overages reduce available budget
When a settled cost exceeds its reserve, the excess SHALL reduce `available`. When `available` is insufficient to cover an overage, it SHALL reach zero, the excess SHALL be reported, and no further dispatch SHALL be authorized until the owner acts.

#### Scenario: Overage blocks further dispatch
- **GIVEN** a reservation with 0.001000 USD available whose next reported cost exceeds its reserve by 0.001500 USD
- **WHEN** the outcome is reconciled
- **THEN** `available` is zero and the excess is reported
- **AND** a further dispatch is refused with `RESERVATION_EXHAUSTED`

### Requirement: Immutable events, projected balances
Accounting changes SHALL be recorded as immutable append-only events, and the four balances SHALL be a projection of those events. Reconciling an already-reconciled attempt SHALL change nothing: no amount SHALL be moved twice and no second event SHALL be appended for the same outcome.

#### Scenario: Reconcile twice
- **GIVEN** an attempt already reconciled with 0.004000 USD released
- **WHEN** reconciliation runs again
- **THEN** the balances and the events are unchanged

### Requirement: No blind retry of ambiguous operations
An `AMBIGUOUS` operation SHALL NOT be re-dispatched. It SHALL be reconciled by request ID first: the run records the provider request and trace IDs and, where the provider exposes them, re-checks the outcome. An outcome the provider cannot confirm SHALL stay unresolved and SHALL be reported to the owner with its IDs, never silently resent. Trace IDs SHALL NOT be assumed to make a result retrievable.

#### Scenario: Ambiguous translation held, not resent
- **GIVEN** a request that timed out after sending and ended `AMBIGUOUS`
- **WHEN** the run resumes
- **THEN** the request is not sent again
- **AND** the reserved amount stays held and the attempt is reported with its request and trace IDs

### Requirement: Owner reconciliation of unresolved charges
The owner SHALL be able to reconcile each unresolved attempt with a decision to settle an amount or to release the hold, recorded with a reason and provenance. Reconciliation SHALL be a financial settlement only; it SHALL NOT invent a translation result. Recovery of a result SHALL be a new run or targeted correction.

#### Scenario: Owner settles an unresolved charge
- **GIVEN** an unresolved charge of 0.010000 USD with a confirmed provider bill
- **WHEN** the owner reconciles it as settled
- **THEN** 0.010000 USD moves from `unresolved` to `settled`
- **AND** the decision and reason are recorded and the accounting is idempotent

#### Scenario: Owner releases an unresolved charge
- **GIVEN** an unresolved charge the owner confirms was never billed
- **WHEN** the owner reconciles it as released
- **THEN** the held amount moves from `unresolved` to `available`
- **AND** no translation result is created

### Requirement: Unresolved charges block completion
A run with any unresolved charge SHALL NOT complete. The held amount SHALL remain in `unresolved` until the owner reconciles it, and the run SHALL report every unresolved charge with its request ID, provider trace IDs and amount.

#### Scenario: Run reported unresolved
- **GIVEN** one `AMBIGUOUS` attempt whose outcome the provider cannot confirm
- **WHEN** the run finishes its other work
- **THEN** the run state is `UNRESOLVED` and reports the held reservation and its IDs

### Requirement: Reported usage is not a bill
Reported usage SHALL be recorded as provider-reported units and computed cost, labeled `USAGE_REPORTED`, and a reservation estimate SHALL be labeled `RESERVATION`. Neither SHALL be presented as a bill or a billing bound.

#### Scenario: Labels stated
- **WHEN** a run reports its accounting
- **THEN** reported usage is labeled `USAGE_REPORTED`
- **AND** reservation amounts are labeled `RESERVATION`, never a billing bound

### Requirement: Ledger integrity
Accounting events SHALL be append-only and immutable. Reconciliation SHALL use exact decimal arithmetic with checked overflow. A workspace whose balances do not sum to the reservation amount SHALL be rejected with exit code 3 and left unmodified.

#### Scenario: Corrupt ledger rejected
- **GIVEN** a workspace whose reservation balances do not sum to its amount
- **WHEN** any run command opens it
- **THEN** the process exits with code 3 and the workspace is unchanged
