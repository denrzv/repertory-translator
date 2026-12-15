# run-execution Specification

## Purpose

Turns one immutable stored plan into a resumable, checkpointed sequential execution run with atomic pre- and post-dispatch transactions, safe resume, candidate persistence with basic provenance, memory-only isolation and crash recovery that never loses or duplicates work. M5 Lite keeps the accepted Groups 1–4 code and excludes concurrency, automatic retry, rollback and external glossary lifecycle.

## Requirements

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
A run SHALL have one persisted state from `ACTIVE`, `COMPLETED` and `UNRESOLVED`. `ACTIVE` means work remains or the run was interrupted and is resumable. `COMPLETED` means every work item is terminal and no charge hold remains; it SHALL NOT imply that every translation succeeded. `UNRESOLVED` means at least one unresolved work item or outstanding charge hold remains, including a hold whose attempt and work item are `SUCCEEDED` or `FAILED` or whose amount is zero.

#### Scenario: Completed run may contain failures
- **GIVEN** a run whose work items are all terminal, one `SUCCEEDED` and one `FAILED`
- **WHEN** the run finishes
- **THEN** its state is `COMPLETED`
- **AND** the report counts one failed item, distinct from success

#### Scenario: Run cannot complete with an unresolved attempt
- **GIVEN** a run with one `SUCCEEDED` work item and one attempt whose outcome is `AMBIGUOUS`
- **WHEN** the run finishes its remaining work
- **THEN** its state is `UNRESOLVED`, not `COMPLETED`

### Requirement: Immutable execution context built once
At run start the executor SHALL build once an immutable execution context from the published plan and deterministic request builder, holding ordered requests with deterministic IDs, plan-item/source-row mappings (including deduplicated rows), effective inputs, hints and glossary entries. It SHALL be stored unchanged, verified against its digest and plan binding, and reused for the session rather than reloaded per response. Later metadata changes SHALL NOT change it.

#### Scenario: Context unchanged by a later glossary change
- **GIVEN** a run whose context lists a transmitted glossary entry
- **WHEN** that entry is retired after the run started
- **THEN** the stored context still lists it, unchanged
- **AND** a new dispatch of the affected request is refused with reason `GLOSSARY_ENTRY_NOT_APPROVED`

#### Scenario: Context digest mismatch is rejected
- **GIVEN** a stored execution context whose digest is not the SHA-256 of its stored JSON or whose plan binding does not match the plan
- **WHEN** it is staged or loaded
- **THEN** it is rejected and never used

#### Scenario: Deduplicated request preserves source-row mappings
- **GIVEN** two provider plan items sharing one effective input that the provider groups into one request
- **WHEN** the execution context is built
- **THEN** the one request item maps to both plan positions and both source rows
- **AND** both plan items remain accounted for by the one dispatch work item

### Requirement: Persisted execution content integrity
The run SHALL persist complete effective provider settings without credentials in canonical form, and the context SHALL bind their content digest and settings fingerprint. When a pricing profile is pinned, the context SHALL distinguish and bind the original profile file digest and the canonical profile content digest. Stored settings and canonical pricing content SHALL be verified against these bindings when loaded.

#### Scenario: Persisted canonical settings and pricing content are verified
- **GIVEN** a persisted run whose stored settings content, settings fingerprint or canonical pricing profile content no longer matches the stored context binding
- **WHEN** the run and context are loaded and verified
- **THEN** verification is refused naming the mismatched binding
- **AND** the context is not used

### Requirement: Reproducible effective settings
The run SHALL persist the complete effective provider settings without credentials, not only their fingerprint, so resume can restore the same requests and re-derive and verify the settings fingerprint. On resume the executor SHALL verify the stored provider contract version, the execution-context digest and, when the plan pins a pricing profile, its pricing; a mock or memory-only run needs no pricing profile. Any mismatch SHALL refuse with exit code 3.

#### Scenario: Settings restored and verified on resume
- **GIVEN** a run started with DeepL settings S and later resumed with a settings file whose effective settings differ
- **WHEN** `run resume` runs
- **THEN** it refuses with exit code 3, naming the mismatch
- **AND** nothing is dispatched

#### Scenario: Mock run needs no pricing profile
- **GIVEN** a mock or memory-only run started with no pricing profile
- **WHEN** it runs and resumes
- **THEN** it needs no pricing profile and verifies its settings and context

### Requirement: Work items from the execution context
From the frozen context the run SHALL derive work items in plan order: `DISPATCH` per provider request, `APPLY` per `MEMORY` item, `OVERSIZED` or `BLOCKED` per unbuilt provider item, and `UNMATCHED` per memory-only item. A provider request's work item SHALL list all its plan positions, and ordering and membership SHALL be fixed at publication.

#### Scenario: Work items in plan order
- **GIVEN** a plan whose scheduled items are two `PROVIDER` requests and one `MEMORY` item
- **WHEN** a run starts
- **THEN** the run has three work items in plan order

#### Scenario: A request covering several items is one work item
- **GIVEN** three plan items sharing one effective input that the provider groups into one request
- **WHEN** a run starts
- **THEN** they are one work item listing all three items, and the run still accounts for every scheduled item

#### Scenario: Oversized item becomes a work item
- **GIVEN** a plan with a provider item that alone exceeds the provider's size limit
- **WHEN** a run starts
- **THEN** that item is a work item reported `OVERSIZED`, never silently dropped or truncated

#### Scenario: Work items are fixed at publication
- **GIVEN** a published run
- **WHEN** new work items are written to it
- **THEN** the write is rejected and the work-item set is unchanged

### Requirement: Complete work item accounting
Work item categories SHALL be disjoint and cover every scheduled plan item exactly once: scheduled plan items SHALL equal dispatched + applied + oversized + blocked + unmatched. No scheduled plan item may disappear.

#### Scenario: Every scheduled item is accounted for exactly once
- **GIVEN** a plan with dispatched, applied, blocked, oversized and unmatched scheduled plan items
- **WHEN** work items are derived from the execution context
- **THEN** each plan position belongs to exactly one work item in its disjoint category
- **AND** the scheduled count equals dispatched + applied + oversized + blocked + unmatched

### Requirement: Sequential execution
The executor SHALL process pending external work in plan order, one external operation at a time. M5 Lite SHALL NOT run concurrent requests and SHALL expose no concurrency tuning; DeepL is the sole real MVP provider, the mock is the offline provider, and the delivered OpenAI adapter remains dormant.

#### Scenario: Requests are sent one at a time in plan order
- **GIVEN** a run with several provider requests
- **WHEN** it executes
- **THEN** at most one external request is in flight at any moment
- **AND** requests are dispatched in plan order

### Requirement: Work item and attempt states
A work item SHALL be in one of `PENDING`, `IN_FLIGHT`, `SUCCEEDED`, `FAILED`, `UNRESOLVED` or `STALE` during M5 Lite (the legacy `RETRY_WAIT` value remains in the schema but is never entered); an attempt SHALL be in one of `IN_FLIGHT`, `SUCCEEDED`, `FAILED` or `UNRESOLVED`. Owner reconciliation SHALL follow budget-accounting “Owner reconciliation of unresolved charges”, retaining the original attempt failure reason.

#### Scenario: Failed outcome terminates the work item
- **GIVEN** a provider request that ends with a non-ambiguous failure outcome
- **WHEN** the outcome is persisted
- **THEN** the work item is `FAILED` with its reason
- **AND** no retry attempt is scheduled

#### Scenario: Reconciliation fails the attempt and work item without a translation
- **GIVEN** an `UNRESOLVED` attempt and work item whose charge the owner reconciles
- **WHEN** the reconciliation commits
- **THEN** the attempt and work item are `FAILED` and the run state is recomputed atomically
- **AND** no candidate is produced

### Requirement: Deterministic resume order
The executor SHALL process work items in plan order and SHALL resume non-terminal items in the same order, skipping terminal items without re-dispatching them. Re-running a completed run with unchanged inputs SHALL dispatch nothing.

#### Scenario: Completed work skipped on resume
- **GIVEN** a run with 500 terminal work items and 10 `PENDING` items, interrupted
- **WHEN** the run resumes
- **THEN** the 500 completed items are not dispatched again
- **AND** only the 10 pending items are processed, in plan order

### Requirement: Atomic transaction boundaries
For each external operation the executor SHALL write in exactly two short transactions, never spanning an HTTP exchange:
- a pre-dispatch transaction that atomically consumes the reservation, commits the `IN_FLIGHT` attempt and transitions the work item to `IN_FLIGHT`;
- a post-response transaction that atomically records the outcome, the usage event, the reservation reconciliation, the candidates and the selection history, and transitions the work item according to the outcome.

#### Scenario: Pre-dispatch transaction is atomic
- **GIVEN** a run about to dispatch a request
- **WHEN** the dispatch begins
- **THEN** the reservation, the `IN_FLIGHT` attempt and the work-item transition commit together, before the first request byte is sent

#### Scenario: Post-response transaction is atomic
- **GIVEN** a successful response
- **WHEN** its outcome is persisted
- **THEN** the outcome, usage event, reconciliation, candidates and selection commit together, or none of them does

### Requirement: Attempt binding and replay protection
Every attempt SHALL bind its request ID, operation, contract version, settings fingerprint, prepared-payload digest and reservation identity/amount before dispatch. Repeated identical outcome, candidate and selection persistence SHALL be idempotent; a conflicting replay SHALL be refused without changing outcomes, candidates, selections, usage or accounting.

#### Scenario: Identical outcome replay is idempotent
- **GIVEN** a completed provider outcome already persisted with its candidate and selection
- **WHEN** the identical outcome is persisted again
- **THEN** no second attempt result, candidate, selection, usage or accounting event is created

#### Scenario: Conflicting replay is refused
- **GIVEN** a persisted outcome
- **WHEN** a different outcome, candidate or selection is replayed for the same attempt or row
- **THEN** it is refused and persisted rows are unchanged

### Requirement: Crash recovery on both sides of persistence
A crash SHALL leave the run recoverable without loss or duplication:
- before the pre-dispatch transaction commits, the work item stays `PENDING` and nothing is sent;
- after it commits, the attempt is `IN_FLIGHT` and SHALL NOT be re-dispatched on resume;
- after the post-response transaction commits, the work item holds its post-outcome state and terminal work is skipped on resume.

#### Scenario: Crash before the pre-dispatch transaction commits
- **GIVEN** a process killed before committing the pre-dispatch transaction
- **WHEN** the run resumes
- **THEN** the work item is still `PENDING` and is dispatched exactly once

#### Scenario: Crash after the pre-dispatch transaction, before the outcome
- **GIVEN** a process killed after committing an `IN_FLIGHT` attempt and before any outcome
- **WHEN** the run resumes
- **THEN** the attempt is not re-dispatched
- **AND** the run reconciles the attempt before any new work on that request

### Requirement: No blind re-dispatch and no automatic retry
A work item whose attempt is `IN_FLIGHT` or whose outcome is unknown SHALL NOT be dispatched again until that attempt is reconciled to a terminal outcome. M5 Lite SHALL NOT automatically retry any outcome: non-success outcomes terminate `FAILED`, while `AMBIGUOUS` is held `UNRESOLVED` with its request and trace IDs for owner reconciliation.

#### Scenario: Ambiguous request is not retried on resume
- **GIVEN** a run interrupted after a request ended `AMBIGUOUS`
- **WHEN** the run resumes
- **THEN** that request is not sent again
- **AND** the attempt is held for reconciliation with its request and trace IDs

#### Scenario: A failed request is not retried automatically
- **GIVEN** a provider that answers `429` or rejects a request
- **WHEN** the run processes it
- **THEN** exactly one request is sent
- **AND** the work item is `FAILED` with the outcome reason and no retry is scheduled

### Requirement: Candidate persistence and provenance
Each successful translation SHALL record an immutable candidate with plan ID and digest, run ID, work-item position, effective input ID, unit ID, snapshot and row key, target text, quality state and created time. A provider or mock candidate also carries attempt, request ID, provider, contract version, settings fingerprint and model; a `MEMORY` candidate carries its evidence IDs and no fabricated external identifiers. Candidates SHALL never be edited or deleted.

#### Scenario: Candidate provenance recorded
- **GIVEN** a mock provider request that succeeds
- **WHEN** the outcome is persisted
- **THEN** a candidate exists with the plan, run, attempt and request IDs, the mock contract version, the settings fingerprint and the effective input ID

#### Scenario: Memory candidate has no external identifiers
- **GIVEN** a `MEMORY` item applied locally from reusable evidence
- **WHEN** its candidate is persisted
- **THEN** it carries the supporting evidence IDs and no provider, model, request or attempt identifiers

### Requirement: Candidate quality and immutability
A candidate SHALL be immutable. Its creation quality state SHALL be `MACHINE_TRANSLATED` for a provider or mock result, `IMPORTED_UNVERIFIED` for a reused `MEMORY` form (preserving the original evidence quality, never promoted), and `FAILED` for no valid result. Execution and quality states stay separate, and a mock result is explicitly marked as mock output.

#### Scenario: Mock output stays distinguishable
- **GIVEN** a run over the mock provider
- **WHEN** its candidates are reported
- **THEN** every candidate states its mock origin
- **AND** none is reported as a real provider translation

#### Scenario: Memory candidate preserves evidence quality
- **GIVEN** reusable evidence whose quality is `IMPORTED_UNVERIFIED`
- **WHEN** a run records a `MEMORY` candidate
- **THEN** the candidate's quality is `IMPORTED_UNVERIFIED`, not promoted

### Requirement: Active candidate without overwriting supplied labels
The run SHALL select at most one active candidate per source row and target language, appended to an append-only selection history. Selecting a candidate SHALL NOT change the imported supplied label, which SHALL remain the only stored supplied value.

#### Scenario: Supplied label preserved by a run
- **GIVEN** a supplied Russian label and a run that produces a candidate for the same row
- **WHEN** the candidate is selected active
- **THEN** the supplied label is unchanged
- **AND** the selection history records the new active candidate

### Requirement: Memory-only isolation
A run of a memory-only plan SHALL apply `MEMORY` items locally, record `UNMATCHED` items as unmatched, and perform no external dispatch of any kind. It SHALL need no reservation, opt-in or credential, and SHALL disable remote verification and fallback.

#### Scenario: Memory-only run stays offline
- **GIVEN** a memory-only plan with `MEMORY` and `UNMATCHED` items
- **WHEN** a run executes it with no credential environment variables
- **THEN** no HTTP request is made and no reservation is created
- **AND** the `MEMORY` items produce candidates and the `UNMATCHED` items are recorded

### Requirement: Memory evidence revalidated before local apply
Before applying a `MEMORY` item locally, the executor SHALL re-read the current workspace and revalidate that its reused form's supporting evidence is still active, its reuse scope still permits the target dataset, and its quality is still usable. A form whose evidence was rejected or invalidated after planning SHALL NOT be applied; the item SHALL be recorded failed or stale with its reason. Reusing evidence SHALL NOT change or promote its stored quality.

#### Scenario: Rejected evidence blocks local apply
- **GIVEN** a `MEMORY` item whose only supporting evidence was rejected after the plan was stored
- **WHEN** the run applies it
- **THEN** no candidate is produced from that form
- **AND** the item records the reason and the completed candidates are unchanged

#### Scenario: Reuse does not promote evidence quality
- **GIVEN** `MEMORY` evidence whose quality is `IMPORTED_UNVERIFIED`
- **WHEN** a run reuses its form to produce a candidate
- **THEN** the evidence's stored quality is still `IMPORTED_UNVERIFIED`

### Requirement: Stale work isolated on resume
Resume SHALL revalidate pending and in-flight work against the current workspace, per item, and SHALL NOT re-dispatch or re-apply an item whose own inputs changed. Completed candidates SHALL never be silently changed or re-dispatched when their inputs later change.

#### Scenario: A stale item is blocked, not redone
- **GIVEN** a pending item whose transmitted glossary entry was retired after the context was built
- **WHEN** the run resumes
- **THEN** that item is not dispatched and is recorded stale with the reason
- **AND** items whose inputs did not change are processed normally

### Requirement: Single-run ownership
A run SHALL be owned by at most one executing process at a time. Mutating run commands SHALL hold the workspace lock for the run's duration, and a second process SHALL be refused while a run is executing. Resume SHALL require a fresh explicit `--opt-in` for any external execution; an opt-in SHALL never be persisted or implied.

#### Scenario: Concurrent process excluded
- **GIVEN** a process executing a run and holding the workspace lock
- **WHEN** a second process tries to resume the same run
- **THEN** it exits with code 3, stating the workspace is in use
- **AND** the first process's writes are unchanged

#### Scenario: Missing credential before dispatch
- **WHEN** the gate refuses a pending request solely for `NO_CREDENTIAL`
- **THEN** the pass stops without a committed attempt, charge or transmission
- **AND** the item stays `PENDING` for explicit resume with a credential and fresh opt-in

### Requirement: Mock resume and interrupted mock attempts
Mock execution is local and SHALL NOT require an external opt-in or budget. Resume SHALL continue pending mock work without an opt-in. An interrupted mock attempt SHALL NOT be resent and SHALL recover terminally without leaving an unresolved financial state.

#### Scenario: Mock resume needs no opt-in
- **GIVEN** a mock run with pending mock work or an interrupted mock attempt
- **WHEN** the run resumes without `--opt-in`
- **THEN** it processes pending mock work and continues normally
- **AND** no external opt-in is required

#### Scenario: Interrupted mock attempt recovers terminally
- **GIVEN** a mock attempt committed `IN_FLIGHT` before a crash
- **WHEN** the run resumes
- **THEN** the attempt is not resent and becomes `FAILED` with reason `IN_FLIGHT_RECOVERY`
- **AND** the work item is `FAILED` and no unresolved financial charge exists

### Requirement: External glossaries disabled in M5 Lite
The M5 Lite execution path SHALL NOT perform any external glossary lookup, entry retrieval or creation and SHALL NOT persist or reconcile remote glossary state. A DeepL request that requires an external glossary SHALL remain refused without altering approved request content: it SHALL NOT be sent without the required glossary or with entries silently stripped.

#### Scenario: DeepL request with an external glossary is not dispatched
- **GIVEN** a DeepL plan item that requires an external glossary and has no verified glossary in the Lite path
- **WHEN** the run attempts to authorize it
- **THEN** no glossary or translation HTTP request is sent and the request is refused
- **AND** no `glossary_resolution` row is created

### Requirement: Bounded execution reads
The execution hot path SHALL reuse the verified session context and read only bounded, indexed data: targeted authorization reads only the request's plan items, relevant evidence and referenced active glossary entries; work-item membership is derived once per session; work items are read by identity with indexed state queries; candidate selection queries are bounded by run and row.

#### Scenario: Session reuses the verified context
- **GIVEN** a run with several provider responses
- **WHEN** the session persists each response
- **THEN** the stored context is loaded and verified once for the session and not per response

#### Scenario: Authorization reads only the request's plan data
- **GIVEN** a plan with many items and many unrelated glossary entries
- **WHEN** one request is authorized
- **THEN** only that request's plan items and referenced glossary entries are read
- **AND** unrelated plan items and glossary entries are not loaded

#### Scenario: Work-item state checks stay bounded
- **GIVEN** a run with many terminal work items
- **WHEN** one response is persisted or the run state is checked
- **THEN** the work item is read by identity and run state uses indexed existence queries
- **AND** no full work-item list is scanned after the response

#### Scenario: Membership is derived once per session
- **GIVEN** a run with several `MEMORY` apply items
- **WHEN** the session applies them
- **THEN** work-item membership is derived once for the session and reused for each item
