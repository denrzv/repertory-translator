# Spec Delta

## Purpose

Turns one immutable stored plan into a resumable, checkpointed execution run with bounded concurrency, deterministic resume, candidate persistence with complete provenance, and crash recovery that never loses or duplicates work.

## ADDED Requirements

### Requirement: Run targets one immutable plan
A run SHALL execute exactly one published plan, named by its plan ID and expected digest. An unknown, staging or unpublished plan, or a digest that does not match the stored plan, SHALL be refused with exit code 2 and SHALL create no run. The run SHALL NOT modify the plan, its items, units or effective inputs.

#### Scenario: Unknown plan
- **WHEN** the user runs `repertory run start --plan 999 --provider mock`
- **THEN** stderr states that plan 999 is unknown
- **AND** no run is created and the process exits with code 2

#### Scenario: Stale plan digest
- **GIVEN** a stored plan 4 and a run requested with a different expected digest
- **WHEN** `run start` runs
- **THEN** it is refused with exit code 2 and no run is created

### Requirement: Run states
A run SHALL have one persisted state from `ACTIVE`, `COMPLETED`, `UNRESOLVED` and `CANCELLED`. `ACTIVE` means work remains or the run was interrupted. `COMPLETED` means every work item is terminal and no charge is unresolved. `UNRESOLVED` means at least one attempt has an unknown outcome held for reconciliation. `CANCELLED` means the owner stopped it and no further work dispatches. A run SHALL reach `COMPLETED` only when every work item is terminal and every charge is reconciled.

#### Scenario: Run cannot complete with an unresolved attempt
- **GIVEN** a run with one `SUCCEEDED` work item and one attempt whose outcome is `AMBIGUOUS`
- **WHEN** the run finishes its remaining work
- **THEN** its state is `UNRESOLVED`, not `COMPLETED`

### Requirement: Immutable execution context built once
At run start the executor SHALL build, once, an execution context from the stored plan and the provider's deterministic request builder: the ordered requests with their request IDs, the item-to-request and key-to-effective-input mappings, and each item's frozen transmitted hints and glossary entries. The context SHALL be stored with the run and SHALL never be mutated. Later memory, glossary or rights changes SHALL NOT change a stored context.

#### Scenario: Context unchanged by a later glossary change
- **GIVEN** a run whose context lists a transmitted glossary entry
- **WHEN** that entry is retired after the run started
- **THEN** the stored context still lists it, unchanged
- **AND** a new dispatch of the affected request is refused with reason `GLOSSARY_ENTRY_NOT_APPROVED`

### Requirement: Work items from the execution context
The run SHALL create one work item per provider request and one per `MEMORY` item, in plan order. `UNMATCHED` items of a memory-only plan SHALL be recorded as unmatched and SHALL NOT become work items. A work item SHALL reference the request ID or effective input it covers.

#### Scenario: Work items in plan order
- **GIVEN** a plan whose scheduled items are two `PROVIDER` requests and one `MEMORY` item
- **WHEN** a run starts
- **THEN** the run has three work items in plan order

### Requirement: Bounded concurrency
The executor SHALL keep at most the configured number of external requests in flight at once, at least 1. Concurrency SHALL bound external HTTP dispatch only; workspace writes SHALL remain serialized short transactions. The bound SHALL be recorded in the run.

#### Scenario: Concurrency bound honored
- **GIVEN** a run with concurrency 2 and 10 provider requests
- **WHEN** it runs
- **THEN** at no moment are more than 2 requests in flight
- **AND** the run records concurrency 2

### Requirement: Deterministic resume order
The executor SHALL process work items in plan order and SHALL resume non-terminal items in the same order, skipping `SUCCEEDED` items without re-dispatching them. Re-running a completed run with unchanged inputs SHALL dispatch nothing.

#### Scenario: Completed work skipped on resume
- **GIVEN** a run with 500 `SUCCEEDED` work items and 10 `PENDING` items, interrupted
- **WHEN** the run resumes
- **THEN** the 500 completed items are not dispatched again
- **AND** only the 10 pending items are processed, in plan order

### Requirement: Checkpoint before dispatch
Before any byte of a request is sent, the executor SHALL persist the attempt in a short transaction that records the request ID, the reservation it will consume and the attempt state `IN_FLIGHT`. No HTTP exchange SHALL begin before that transaction commits.

#### Scenario: Attempt persisted before the request leaves
- **GIVEN** a run about to dispatch a request
- **WHEN** the dispatch begins
- **THEN** the attempt row is committed before the first request byte is sent

### Requirement: Crash recovery on both sides of persistence
A crash SHALL leave the run recoverable without loss or duplication:
- before the attempt commits, the work item stays `PENDING` and nothing is sent;
- after the attempt commits, the attempt is `IN_FLIGHT` and SHALL NOT be re-dispatched on resume;
- after a successful outcome and its candidates and usage are committed, the work item is `SUCCEEDED` and is skipped on resume.

#### Scenario: Crash before the attempt commits
- **GIVEN** a process killed before persisting the attempt
- **WHEN** the run resumes
- **THEN** the work item is still `PENDING` and is dispatched exactly once

#### Scenario: Crash after the attempt commits, before the outcome
- **GIVEN** a process killed after committing an `IN_FLIGHT` attempt and before any outcome
- **WHEN** the run resumes
- **THEN** the attempt is not re-dispatched
- **AND** the run reconciles the attempt before any new work on that request

### Requirement: No blind re-dispatch of an in-flight attempt
A work item whose attempt is `IN_FLIGHT` or whose outcome is unknown SHALL NOT be dispatched again until that attempt is reconciled to a terminal outcome. Reconciliation SHALL follow the `budget-accounting` requirements; it never silently resends a billable request whose outcome is unknown.

#### Scenario: Ambiguous request is not retried on resume
- **GIVEN** a run interrupted after a request ended `AMBIGUOUS`
- **WHEN** the run resumes
- **THEN** that request is not sent again
- **AND** the attempt is held for reconciliation with its request and trace IDs

### Requirement: Candidate persistence and provenance
Each successful translation SHALL record an immutable candidate carrying its provenance: plan ID and digest, run ID, attempt ID, request ID, provider name and contract version, settings fingerprint, model or model type, effective input ID, unit ID, snapshot and row key, target text, quality state, created time, and for `MEMORY` items the supporting evidence IDs. Candidates SHALL never be edited or deleted.

#### Scenario: Candidate provenance recorded
- **GIVEN** a mock provider request that succeeds
- **WHEN** the outcome is persisted
- **THEN** a candidate exists with the plan, run, attempt and request IDs, the mock contract version, the settings fingerprint and the effective input ID

### Requirement: Active candidate without overwriting supplied labels
The run SHALL select at most one active candidate per source row and target language, appended to an append-only selection history. Selecting a candidate SHALL NOT change the imported supplied label, which SHALL remain the only stored supplied value.

#### Scenario: Supplied label preserved by a run
- **GIVEN** a supplied Russian label and a run that produces a candidate for the same row
- **WHEN** the candidate is selected active
- **THEN** the supplied label is unchanged
- **AND** the selection history records the new active candidate

### Requirement: Retry limits
The executor SHALL retry only transient outcomes — `RATE_LIMITED` after its delay, `NOT_SENT`, and `INVALID_OUTPUT` where policy allows — with backoff and jitter, at most the configured attempt limit. `REJECTED` and `QUOTA_EXHAUSTED` SHALL NOT be retried unchanged. `AMBIGUOUS` SHALL never be retried without reconciliation.

#### Scenario: Rejected request is not retried
- **GIVEN** a provider that answers `400`
- **WHEN** the run processes the request
- **THEN** exactly one request is sent
- **AND** the work item is `FAILED` with reason `REJECTED`

#### Scenario: Transient retry bounded
- **GIVEN** a provider that answers `429` and an attempt limit of 2
- **WHEN** the run processes the request
- **THEN** at most 2 attempts are sent and the work item then records `FAILED`

### Requirement: Memory-only isolation
A run of a memory-only plan SHALL apply `MEMORY` items locally, record `UNMATCHED` items as unmatched, and perform no external dispatch of any kind — translation, glossary or otherwise. It SHALL need no reservation, opt-in or credential, and SHALL disable remote verification and fallback.

#### Scenario: Memory-only run stays offline
- **GIVEN** a memory-only plan with `MEMORY` and `UNMATCHED` items
- **WHEN** a run executes it with no credential environment variables
- **THEN** no HTTP request is made and no reservation is created
- **AND** the `MEMORY` items produce candidates and the `UNMATCHED` items are recorded

### Requirement: Stale work isolated on resume
When the memory revision or glossary version recorded in the run differs from the current workspace, resume SHALL not re-dispatch pending work and SHALL report the affected items as stale, without changing completed candidates. A run whose inputs changed SHALL require a new plan or run.

#### Scenario: Glossary change makes resume stale
- **GIVEN** a run pinned to glossary version 2 and a workspace now at version 3
- **WHEN** the run resumes
- **THEN** no request is dispatched
- **AND** the pending items are reported stale with the version difference

### Requirement: Targeted correction and rollback
`run rollback` SHALL revert an active candidate to an earlier selected candidate, or to no candidate, by appending to the selection history, without changing the supplied label or any candidate. Targeted correction SHALL be a new run over a filtered plan, leaving unrelated candidates unchanged.

#### Scenario: Rollback preserves history
- **GIVEN** a row with active candidate B selected after candidate A
- **WHEN** the run is rolled back to candidate A
- **THEN** A becomes active again
- **AND** both candidates and the selection history are unchanged, and the supplied label is untouched

### Requirement: Uniform rules for every external operation
The reservation, permit, no-blind-retry, retry-limit and persistence guarantees SHALL apply identically to every external operation of a run — translation and glossary operations in M5. Memory-only isolation SHALL disable them all.

#### Scenario: Glossary operation obeys the same rules
- **GIVEN** a DeepL run whose glossary creation times out (`GLOSSARY_CREATE_UNCERTAIN`)
- **WHEN** the run resumes
- **THEN** the creation is not blindly repeated
- **AND** the entry set is reconciled by a later lookup under new permits
