# Spec Delta

## Purpose

Turns one immutable stored plan into a resumable, checkpointed execution run with bounded concurrency, deterministic and authorized resume, atomic pre- and post-dispatch transactions, candidate persistence with complete provenance, and crash recovery that never loses or duplicates work.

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
A run SHALL have one persisted state from `ACTIVE`, `COMPLETED` and `UNRESOLVED`. `ACTIVE` means work remains or the run was interrupted and is resumable. `COMPLETED` means every work item is terminal and every charge is reconciled; it SHALL NOT imply that every translation succeeded. `UNRESOLVED` means at least one attempt is held for reconciliation.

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
At run start the executor SHALL build once an immutable execution context from the published stored plan and the deterministic request builder, holding ordered requests with deterministic IDs, all plan-item source-row mappings (including deduplicated rows), effective inputs, and frozen hints and glossary entries. It SHALL be stored unchanged, verified against its digest and plan binding when staged or loaded, and never rebuilt per request. Later metadata changes SHALL NOT change it.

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

### Requirement: Bounded concurrency
The executor SHALL keep at most the configured number of external requests in flight at once. The bound SHALL be a validated integer, default 4, at most 16, recorded in the run. Concurrency SHALL bound external HTTP only; workspace writes SHALL remain serialized short transactions.

#### Scenario: Concurrency bound honored
- **GIVEN** a run with concurrency 2 and 10 provider requests
- **WHEN** it runs
- **THEN** at no moment are more than 2 requests in flight
- **AND** the run records concurrency 2

### Requirement: Work item and attempt states
A work item SHALL be in one of `PENDING`, `IN_FLIGHT`, `RETRY_WAIT`, `SUCCEEDED`, `FAILED`, `UNRESOLVED` or `STALE`, and an attempt SHALL be in one of `IN_FLIGHT`, `SUCCEEDED`, `FAILED`, `RETRYABLE` or `UNRESOLVED`. A `RETRYABLE` attempt SHALL put its work item in `RETRY_WAIT` without terminating it, and each retry SHALL create a new attempt and a new permit. An `UNRESOLVED` work item SHALL transition to `FAILED` when the owner reconciles the charge, with no translation result.

#### Scenario: Retry-wait does not terminate the work item
- **GIVEN** a work item whose attempt ended `RETRYABLE` with retries remaining
- **WHEN** the outcome is persisted
- **THEN** the work item is `RETRY_WAIT`, not `FAILED`
- **AND** a later retry creates a new attempt with a fresh permit

#### Scenario: Retry limit reached terminates the work item
- **GIVEN** a `RETRY_WAIT` work item at its attempt limit
- **WHEN** the run processes it
- **THEN** the work item is `FAILED` and no further attempt is created

#### Scenario: Reconciliation fails the work item without a translation
- **GIVEN** an `UNRESOLVED` work item whose charge the owner reconciles
- **WHEN** the reconciliation commits
- **THEN** the work item is `FAILED`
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

### Requirement: Crash recovery on both sides of persistence
A crash SHALL leave the run recoverable without loss or duplication:
- before the pre-dispatch transaction commits, the work item stays `PENDING` and nothing is sent;
- after it commits, the attempt is `IN_FLIGHT` and SHALL NOT be re-dispatched on resume;
- after the post-response transaction commits, the work item holds its post-outcome state — terminal and skipped on resume, or `RETRY_WAIT` and retried after its delay.

#### Scenario: Crash before the pre-dispatch transaction commits
- **GIVEN** a process killed before committing the pre-dispatch transaction
- **WHEN** the run resumes
- **THEN** the work item is still `PENDING` and is dispatched exactly once

#### Scenario: Crash after the pre-dispatch transaction, before the outcome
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

### Requirement: Retry decision matrix
Retry SHALL follow the outcome classification, not billing certainty alone. `RATE_LIMITED` (after its `Retry-After`) and transient `NOT_SENT` are retried; each retry creates a new attempt, permit and reservation, while any previous unknown charge stays held. `INVALID_OUTPUT` is not retried by default; `REJECTED`, `QUOTA_EXHAUSTED`, permanent `NOT_SENT` and unreconciled `AMBIGUOUS` are never retried. Retries are bounded, with backoff and jitter.

#### Scenario: Rejected request is not retried
- **GIVEN** a provider that answers `400`
- **WHEN** the run processes the request
- **THEN** exactly one request is sent
- **AND** the work item is `FAILED` with reason `REJECTED`

#### Scenario: Permanent refusal is not retried
- **GIVEN** a request refused by the gate with reason `NO_OPT_IN`
- **WHEN** the run processes it
- **THEN** no retry is scheduled and the work item is `FAILED` with reason `NO_OPT_IN`

#### Scenario: Invalid output is not retried by default
- **GIVEN** a provider that answers an `INVALID_OUTPUT` result and the default retry policy
- **WHEN** the run processes the request
- **THEN** exactly one request is sent and the work item is `FAILED` with reason `INVALID_OUTPUT`

#### Scenario: Rate-limited retry reserves fresh while the charge stays held
- **GIVEN** a request that ended `RATE_LIMITED` with a held unknown charge
- **WHEN** the run retries it after the delay
- **THEN** the retry reserves a fresh estimate and creates a new attempt and permit
- **AND** the previous unknown charge remains held

#### Scenario: Known rejection differs from unknown execution
- **GIVEN** a `RATE_LIMITED` outcome, a known refusal with unknown billing, and an `AMBIGUOUS` outcome whose execution is unknown
- **WHEN** the run decides what to do
- **THEN** the `RATE_LIMITED` request is retried after its delay
- **AND** the `AMBIGUOUS` request is never retried without reconciliation

#### Scenario: Transient retry bounded
- **GIVEN** a provider that answers `429` and a max-attempts of 2
- **WHEN** the run processes the request
- **THEN** at most 2 attempts are sent and the work item then records `FAILED`

### Requirement: Retry state persists across restarts
The executor SHALL persist each attempt's sequence, its retry count, any scheduled retry time, and the retry-policy identity. Resume SHALL continue from the persisted retry state and SHALL never reset the retry limit or resend an ambiguous request.

#### Scenario: Retry limit not reset on resume
- **GIVEN** a run with max-attempts 2 that used one attempt before a crash
- **WHEN** the run resumes and the provider still answers `429`
- **THEN** at most one further attempt is sent
- **AND** the retry count is not reset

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
A candidate SHALL be immutable. Its creation quality state SHALL be `MACHINE_TRANSLATED` for a provider or mock result, `IMPORTED_UNVERIFIED` for a reused `MEMORY` form (preserving the original evidence quality, never promoted), and `FAILED` for no valid result. Staleness SHALL be a derived status or append-only event, never an in-place mutation; execution and quality states stay separate, and a mock result is explicitly marked as mock output.

#### Scenario: Staleness is derived, not a mutation
- **GIVEN** a completed candidate whose glossary entry is later retired
- **WHEN** the candidate is reported
- **THEN** its stored bytes are unchanged
- **AND** it is reported stale via a derived status, not by editing the candidate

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
A run of a memory-only plan SHALL apply `MEMORY` items locally, record `UNMATCHED` items as unmatched, and perform no external dispatch of any kind — translation, glossary or otherwise. It SHALL need no reservation, opt-in or credential, and SHALL disable remote verification and fallback.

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
Resume SHALL revalidate pending and in-flight work against the current workspace, per item, and SHALL NOT re-dispatch or re-apply an item whose own inputs changed. A completed candidate whose inputs were later superseded SHALL be reported stale via a derived status, never silently changed or re-dispatched.

#### Scenario: A stale item is blocked, not redone
- **GIVEN** a pending item whose transmitted glossary entry was retired after the context was built
- **WHEN** the run resumes
- **THEN** that item is not dispatched and is reported stale with the reason
- **AND** items whose inputs did not change are processed normally

### Requirement: Targeted correction and rollback
`run rollback` SHALL restore the selection immediately preceding the selection being reverted — the most recent prior selection for that row, or no candidate — by appending to the selection history, without changing the supplied label or any candidate. It SHALL NOT silently overwrite a candidate selected by a later run. Targeted correction SHALL be a new run over a filtered plan.

#### Scenario: Rollback preserves history
- **GIVEN** a row with active candidate B selected after candidate A
- **WHEN** the run is rolled back to candidate A
- **THEN** A becomes active again
- **AND** both candidates and the selection history are unchanged, and the supplied label is untouched

#### Scenario: Rollback refuses to overwrite a newer run's selection
- **GIVEN** a row whose active candidate was selected by run 5, and rollback requested on run 4
- **WHEN** `run rollback --run 4` runs
- **THEN** it refuses and the run 5 selection is unchanged

### Requirement: Single-run ownership
A run SHALL be owned by at most one executing process at a time. Mutating run commands SHALL hold the workspace lock for the run's duration, and a second process SHALL be refused while a run is executing. Resume SHALL require a fresh explicit `--opt-in` for any external execution; an opt-in SHALL never be persisted or implied.

#### Scenario: Concurrent process excluded
- **GIVEN** a process executing a run and holding the workspace lock
- **WHEN** a second process tries to resume the same run
- **THEN** it exits with code 3, stating the workspace is in use
- **AND** the first process's writes are unchanged

### Requirement: Uniform rules and attempt identity for every external operation
The permit, no-blind-retry, retry-limit, transaction-boundary and persistence guarantees SHALL apply identically to every external operation of a run — translation, glossary lookup, entry retrieval and creation — and every such operation SHALL have its own attempt identity and checkpoint. A successful glossary operation SHALL NOT complete the translation work item it serves. Memory-only isolation SHALL disable them all.

#### Scenario: Glossary operation needs no reservation
- **GIVEN** a DeepL run whose glossary lookup is authorized
- **WHEN** the lookup is dispatched
- **THEN** it is counted in the outcome and consumes no reservation

#### Scenario: Uncertain glossary creation creates no charge
- **GIVEN** a DeepL glossary creation that ends `GLOSSARY_CREATE_UNCERTAIN`
- **WHEN** its outcome is persisted
- **THEN** no accounting event and no unresolved charge is recorded
- **AND** the entry set is reconciled by a later lookup, never by a financial charge

#### Scenario: Glossary operation has its own attempt
- **GIVEN** a DeepL run whose glossary creation times out (`GLOSSARY_CREATE_UNCERTAIN`)
- **WHEN** the run resumes
- **THEN** the creation attempt is not blindly repeated
- **AND** the entry set is reconciled by a later lookup under new permits

#### Scenario: Glossary success does not complete the translation work item
- **GIVEN** a translation work item whose required glossary is verified
- **WHEN** the glossary resolution succeeds
- **THEN** the translation work item is still `PENDING` or `IN_FLIGHT`
- **AND** only its translation attempt completes it
