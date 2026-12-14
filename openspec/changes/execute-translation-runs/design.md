# Design

## Context

See proposal.md for motivation and scope. M4 delivered the provider port, `RequestBuilder` (deterministic request IDs from a stored plan), `DispatchGate` with single-use in-memory permits, `GlossaryResolver`, the hardened `HttpTransport`, provider settings and their fingerprint, and the `provider` CLI. Two M4 gaps are now closed: the reservation ledger had no production implementation (the gate's `ReservationLedger` port is in-memory in tests), and single-use permits did not survive a crash. ADR-007 records the accepted direction: reserve before dispatch, checkpoint outcomes, reconcile ambiguous attempts, bound retries, keep HTTP outside SQLite transactions, and accept that a run may pause with unresolved charges (no exactly-once billing).

The M4 backlog (design Risks) is also resolved here: the gate rebuilt the full request set and re-evaluated every memory hint per authorization, which is quadratic at real scale.

## Goals / Non-Goals

**Goals:**
- A resumable run over one immutable plan with deterministic, bounded-concurrency dispatch and crash-safe checkpoints on both sides of persistence.
- A persistent, scoped reservation ledger with atomic reserve-before-dispatch and idempotent reconcile-after, holding unresolved charges instead of guessing.
- Immutable candidates with complete provenance and an append-only active-selection history that never touches supplied labels.
- Targeted current-authorization checks per request against a context built once, eliminating the quadratic rebuild.
- Persistent DeepL glossary resolution state so an uncertain creation is reconciled by a later lookup, never recreated.

**Non-Goals:**
- The semantic verifier, repair prompts, risk detection and their rules (M6). The run state machine reserves a post-translation phase slot but M5 executes translation and glossary operations only.
- A request cache, provider billing guarantees, provider-side cost import, and any change to recorded rights or source data.
- Optimizing the DeepL request count (M7 benchmark).

## Decisions

### D1 — Packages and ports

| Package | Contents |
|---|---|
| `domain.execution` | `Run`, `RunState`, `WorkItem` (`DISPATCH`, `APPLY`, `UNMATCHED`), `WorkItemState`, `Attempt`, `AttemptState`, `ExecutionContext` (immutable), `TranslationCandidate` (immutable, provenance), `ActiveSelection`, `RunReport` |
| `domain.accounting` | `BudgetReservation`, `UsageEvent`, `Reconciliation`, `UnresolvedCharge`, exact `Money` |
| `application.execution` | ports `RunRepository`, `CandidateRepository`, `ExecutionClock`; services `RunOrchestrator`, `ExecutionContextBuilder`, `WorkScheduler`, `ResumeService`, `RollbackService` |
| `application.accounting` | port `ReservationLedger` (persistent); `UsageReconciler`, `ReservationFactory` |
| `application.provider` (M4) | reused unchanged: `RequestBuilder`, `DispatchGate`, `PermitRegistry`, `DispatchService`, `GlossaryResolver` |
| `adapter.out.sqlite` | run, candidate, ledger, usage and glossary-resolution repositories |
| `adapter.in.cli` | `RunCommand` and `RunRenderer` |

The `DispatchGate` now consumes the persistent `ReservationLedger` (D6) and authorizes requests from the `ExecutionContext` (D3). New ArchUnit rules, each with a non-vacuity check: only `RunOrchestrator` creates `Attempt` and `TranslationCandidate`; only `UsageReconciler` and `ReservationFactory` write the ledger; network APIs stay inside `adapter.out.*` (already enforced); `adapter.out.mock` uses no network API.

### D2 — Immutable execution context

`ExecutionContextBuilder` runs the M4 `RequestBuilder` once at `run start` and stores the result with the run: the ordered requests (request IDs), the item-to-request and key-to-effective-input mappings, and each item's frozen transmitted hints and glossary entries. The context is immutable; nothing later rewrites it. Request IDs and payload digests are therefore identical to M4's, so the `DispatchGate` finds a request by its ID from the context without rebuilding the plan (dispatch-authorization "Payload provenance", "Targeted current authorization"). A run stores the memory revision and glossary version it read to detect stale work on resume (run-execution "Stale work isolated on resume").

*Alternative rejected:* rebuilding per authorization (M4) — quadratic at 22k requests over 55k items. *Alternative rejected:* storing only request IDs and re-reading items per dispatch — re-introduces the per-request plan scan and the hint re-evaluation.

### D3 — Work items

One work item per provider request (`DISPATCH`) and one per `MEMORY` item (`APPLY`), in plan order. `UNMATCHED` items (memory-only plans) are recorded, not dispatched. `DISPATCH` items carry their request ID; `APPLY` items carry the reused form and supporting evidence IDs. Work-item states: `PENDING`, `IN_FLIGHT`, `SUCCEEDED`, `FAILED`, `UNRESOLVED`, `STALE`.

### D4 — Run state machine

Run states `ACTIVE`, `COMPLETED`, `UNRESOLVED`, `CANCELLED`. `run start` refuses a memory-only or non-dispatchable plan (cli-contract "Run start refuses a non-dispatchable plan"). Each attempt transitions its work item atomically; the run's own state is derived from its work items and the ledger at read time, but the terminal `COMPLETED`/`UNRESOLVED` decision is committed when work ends. A crash mid-run leaves the run `ACTIVE` with committed `IN_FLIGHT` attempts, which `run resume` reconciles.

### D5 — Checkpoint and crash recovery

The two-phase write, strictly outside HTTP:

1. **Before send.** Commit the `Attempt` (`IN_FLIGHT`) with the request ID and the reservation ID in one short transaction. Only then may a byte be sent.
2. **After response.** In one short transaction, record the outcome, reconcile the reservation (D6), and for a success insert the candidate(s) and the selection.

Crash matrix (run-execution "Crash recovery on both sides of persistence"):

| Crash point | On resume |
|---|---|
| Before step 1 commits | work item stays `PENDING`; nothing was sent; dispatch normally |
| After step 1, before/after send, before outcome | attempt `IN_FLIGHT`; not re-dispatched; reconciled by request ID (D6) |
| After outcome committed | work item `SUCCEEDED`; skipped |

The in-memory `PermitRegistry` still enforces single use within a process; the committed `Attempt` plus reconciliation enforces it across restarts (dispatch-authorization "Single-use permits").

### D6 — Reservation ledger and reconciliation

`ReservationLedger` becomes a persistent SQLite port. A reservation is scoped to plan ID + digest, provider, operation and currency, with exact-decimal `total` and `unused`. `run start` creates one reservation from `--budget <CUR>:<amount>` (the owner seeds it; amounts are decimal strings, ISO 4217, exact arithmetic). The gate's atomic consume (dispatch-authorization "Scoped, atomic budget reservation") runs unchanged against the persistent ledger.

Reconciliation after each outcome (budget-accounting "Reconcile after dispatch"):

| Outcome billing certainty | Ledger action |
|---|---|
| `NOT_TRANSMITTED` | release the full reserved estimate |
| `USAGE_REPORTED` | release `reserved − reportedCost`, floored at 0; record any overage |
| `UNKNOWN` | hold the reserved amount as an unresolved charge |

Reconciliation is idempotent: a reconciled attempt is never released twice. `AMBIGUOUS` is never retried (budget-accounting "No blind retry of ambiguous operations"). The run records provider request and trace IDs (`X-Trace-ID`, `x-request-id`); where a provider exposes a way to confirm a past operation (a DeepL glossary re-lookup), the executor reconciles by request; otherwise the charge stays unresolved and is reported to the owner for manual reconciliation. Reported usage is labeled `USAGE_REPORTED`, estimates `RESERVATION`; neither is a bill.

*Alternative rejected:* releasing the full estimate on every `UNKNOWN` outcome — that would silently overspend the owner's budget. *Alternative rejected:* treating reported usage as the bill and debiting it — reported usage is not a bill, and the exact bill is unknown.

### D7 — Concurrency and scheduling

`WorkScheduler` keeps at most `--concurrency` requests in flight (a bounded semaphore), dispatching in plan order, and writes every outcome through the serialized SQLite connection as it arrives. Concurrency bounds HTTP only; workspace writes stay serialized short transactions, so no SQLite contention arises and no transaction spans a request (workspace-storage "Run writes in short transactions").

### D8 — Candidate and selection persistence

`translation_candidate` rows are immutable and content-addressed by a candidate ID. Provenance fields per run-execution "Candidate persistence and provenance": plan ID + digest, run ID, attempt ID, request ID, provider + contract version, settings fingerprint, model/model type, effective input ID, unit ID, snapshot + row key, target text, quality state (`MACHINE_TRANSLATED` for provider, `AUTO_CHECKED` later, `STALE`, `FAILED`), created time, and evidence IDs for `APPLY` items. `active_translation` keeps an append-only selection history per (snapshot, row key, target language). Selecting a candidate never writes `source_rubric.supplied_ru`. `run rollback` appends a revert to the history.

### D9 — Retry policy

Retry only transient outcomes, bounded by `--max-attempts`, with exponential backoff and jitter: `RATE_LIMITED` after its `Retry-After`, `NOT_SENT`, and `INVALID_OUTPUT` where policy allows. `REJECTED` and `QUOTA_EXHAUSTED` are never retried unchanged. `AMBIGUOUS` is never retried without reconciliation (run-execution "Retry limits"). Each retry reserves a fresh estimate and gets a fresh permit; a consumed permit is never reused.

### D10 — Persistent glossary reconciliation

A new `glossary_resolution` table keyed by the entry-set content digest (`deepl-glossary-v2`) records whether the derived name is claimed and, once verified, the glossary ID, content digest and verification time. `GlossaryResolver` persists its claim on any transmitted creation that was not definitively refused and persists a verified ID on success. On resume, a claimed entry set is reconciled by a lookup under new permits (deepl-provider "Persistent glossary resolution state"); a verified glossary is reused only after its content is re-verified. A `4xx` refusal is not claimed, so a later run may create again.

### D11 — Schema (V005)

`V005__execution.sql` adds:

| Table | Key | Contents and invariants |
|---|---|---|
| `translation_run` | `run_id` (`AUTOINCREMENT`) | `plan_id` (FK), plan digest, provider, settings fingerprint, `status` (`STAGING`/`PUBLISHED` → run states), `concurrency`, `max_attempts`, pinned memory revision and glossary version, `context_json` (the immutable execution context), `created_at` |
| `work_item` | `(run_id, position)` | kind, request ID or effective input ID, state, current attempt sequence |
| `translation_attempt` | `(run_id, position, seq)` | state, request ID, reservation ID + reserved amount, outcome, billing certainty, provider trace/request IDs, timestamps |
| `translation_candidate` | `candidate_id` | provenance fields of D8; immutable |
| `active_translation` | `(snapshot_id, row_key, target_language, seq)` | candidate ID or null (revert); append-only |
| `usage_event` | `(run_id, seq)` | request ID, operation, provider, contract version, fingerprint, reserved estimate, reported usage or `UNKNOWN`, billing certainty, outcome, currency, trace IDs; append-only |
| `budget_reservation` | `reservation_id` | scope, currency, `total`, `unused`, `reserved`; exact decimal |
| `glossary_resolution` | `content_digest` | claimed flag, verified glossary ID + content digest + verification time |

Run creation stages the run and its work items in batches, then publishes in one short transaction; recovery deletes only `STAGING` run rows. Candidates, attempts, usage events, selections and resolution rows are append-only. Monetary columns store scale-6 integer minor units with a separate scale column, never floating point.

### D12 — CLI

`run start --plan <id> --provider mock|deepl|openai [--settings <file>] [--concurrency <n>] [--max-attempts <n>] [--budget <CUR>:<amount>] [--opt-in] [--json]`. `--opt-in` is the explicit opt-in the gate requires; it is never implied. `run resume --run <id>`, `run status --run <id> [--jsonl]`, `run list`, `run rollback --run <id> [--row <key>]`. `run status` and `run list` are read-only and read no credential. Diagnostics are redacted per `diagnostic-logging`; amounts are decimal strings.

### D13 — Testing

- **Unit.** Execution-context immutability; work-item ordering; state transitions; the retry policy (bounded, no `REJECTED`/`QUOTA_EXHAUSTED`/`AMBIGUOUS` retry); ledger reserve/reconcile/release/hold arithmetic (including overage and idempotence); exact-decimal money; candidate provenance; selection history and rollback.
- **Crash recovery (SQLite + WireMock).** Kill the process (or abort the write) at each crash point of D5 and assert the resume matrix: no duplicate dispatch, no lost `SUCCEEDED` work, `IN_FLIGHT` attempts reconciled and never resent.
- **Concurrency.** A bounded in-flight count under a slow stub; deterministic resume order; 16-thread reservation consumption (no over-reservation).
- **Reconciliation.** `AMBIGUOUS` translation held and reported with trace IDs; DeepL glossary creation reconciled by a later lookup, never recreated; a `4xx` creation re-attemptable.
- **Memory-only.** No HTTP, no reservation, no credential read; `MEMORY` applied, `UNMATCHED` recorded.
- **Redaction.** Debug logs and run output contain no source text, translation, glossary term or hint.
- **Offline evidence.** A `mock` run over the synthetic permitted plan fixture to completion, interrupted at a checkpoint and resumed; counts recorded in the PR.

### D14 — Documentation

New `docs/execution.md` (run model, states, crash matrix, ledger and reconciliation, retry policy, glossary reconciliation). Updates to README (M5 status, `run` commands), `docs/architecture.md` (packages, run flow, ledger), `docs/domain-model.md` (Run/WorkItem/Attempt/UsageEvent/BudgetReservation), `docs/database-schema.md` (M5 tables), `docs/roadmap.md`, and `docs/translation-providers.md` (M5 reconciliation now delivered; remove the "belongs to M5" notes).

## Risks / Trade-offs

- **A run may pause with unresolved charges (ADR-007).** → Held reservations and trace IDs are reported to the owner; nothing is resent. No exactly-once billing is claimed.
- **Reconciliation by request ID is limited.** DeepL and OpenAI expose no documented "retrieve a past request" endpoint for translations. → Glossary creation is reconcilable by re-lookup; translation ambiguity stays unresolved and is surfaced with IDs for manual reconciliation against the bill.
- **The conservative reservation estimate over-holds budget.** → Unused amount is released on every reconciled outcome, so a long run does not exhaust the reservation on estimates alone.
- **Concurrency multiplies in-flight ambiguous attempts.** → The concurrency bound, the single-writer ledger and per-attempt checkpoints keep each attempt independently reconcilable.
- **Stale-work detection pins only memory/glossary versions.** → Rights and evidence activity are re-checked per dispatch (dispatch-authorization); a deeper input-change audit is M6/M7.
- **SQLite is the only writer.** → Concurrency is HTTP-only; the workspace lock and short transactions keep writes serialized and crash-safe.
- **Fixture leakage.** → All fixtures are synthetic; Gitleaks and the existing no-real-data rules apply.

## Migration Plan

One additive migration (`V005__execution.sql`); no existing table changes. Rollback is reverting the change; the new tables are inert to earlier milestones. No data migration, no re-import.

## Open Questions

None. All decisions that would change the specs, the approach or the task breakdown are resolved above.
