# Design

## Context

See proposal.md for motivation and scope. M4 delivered the provider port, `RequestBuilder` (deterministic request IDs from a stored plan), `DispatchGate` with single-use in-memory permits, `GlossaryResolver`, the hardened `HttpTransport`, provider settings and their fingerprint, and the `provider` CLI. Two M4 gaps are closed here: the reservation ledger had no production implementation (the gate's `ReservationLedger` port is in-memory in tests), and single-use permits did not survive a crash. ADR-007 records the accepted direction: reserve before dispatch, checkpoint outcomes, reconcile ambiguous attempts, bound retries, keep HTTP outside SQLite transactions, and accept that a run may pause with unresolved charges (no exactly-once billing).

The M4 backlog (design Risks) is also resolved: the gate rebuilt the full request set and re-evaluated every memory hint per authorization, which is quadratic at real scale. This design therefore **adapts** the M4 gate and resolver rather than reusing them unchanged: the gate consumes a persistent ledger and authorizes from a stored execution context, and the resolver persists its state and is checkpointed per operation.

## Goals / Non-Goals

**Goals:**
- A resumable run over one immutable plan with deterministic, bounded-concurrency dispatch and two atomic transactions per operation (pre-dispatch, post-response), never spanning HTTP.
- A persistent, scoped reservation ledger with four non-negative balances (`available`, `outstanding`, `settled`, `unresolved`), immutable accounting events, and an owner-controlled reconciliation command.
- A retry policy decided by outcome classification with persisted counters, backoff and jitter, never reset on resume.
- Immutable candidates with complete provenance and an append-only active-selection history that never touches supplied labels.
- Targeted current checks and per-item staleness, eliminating the quadratic rebuild and the global-staleness ambiguity.
- Reproducible resume: full effective settings persisted (no credentials), verified on resume, with a fresh explicit opt-in and single-process ownership.
- Persistent DeepL glossary resolution with per-operation attempt identity and a pre-POST claim, so a crash after POST never permits recreation.

**Non-Goals:**
- The semantic verifier, repair prompts, risk detection and their rules (M6). The run state machine reserves a post-translation phase slot but M5 executes translation and glossary operations only.
- A request cache, provider billing guarantees, provider-side cost import, and any change to recorded rights or source data.
- Optimizing the DeepL request count (M7 benchmark).

## Decisions

### D1 — Packages and ports

| Package | Contents |
|---|---|
| `domain.execution` | `Run`, `RunState`, `WorkItem` (`DISPATCH`, `APPLY`, `BLOCKED`, `OVERSIZED`, `UNMATCHED`), `WorkItemState`, `Attempt`, `AttemptState`, `ExecutionContext` (immutable), `TranslationCandidate` (immutable, provenance), `ActiveSelection`, `RunReport` |
| `domain.accounting` | `BudgetReservation` (four balances), `AccountingEvent` (`RESERVE`, `RELEASE`, `SETTLE`, `HOLD`, `RESOLVE`), `UsageEvent`, `UnresolvedCharge`, exact `Money` |
| `application.execution` | ports `RunRepository`, `CandidateRepository`, `ExecutionClock`; services `RunOrchestrator`, `ExecutionContextBuilder`, `WorkScheduler`, `ResumeService`, `ReconcileService`, `RollbackService` |
| `application.accounting` | persistent `ReservationLedger` port; `UsageReconciler`, `ReservationFactory` |
| `application.provider` (M4) | reused and adapted: `RequestBuilder` (wrapped by the context builder), `DispatchGate` (adapted in Group 4 to the single persistent M5 accounting ledger, which remains the only financial source of truth), `PermitRegistry`, `DispatchService`, `GlossaryResolver` (persists state, checkpointed per operation) |
| `adapter.out.sqlite` | run, candidate, ledger, accounting, usage and glossary-resolution repositories |
| `adapter.in.cli` | `RunCommand` and `RunRenderer` |

New ArchUnit rules, each with a non-vacuity check: only `RunOrchestrator` creates `Attempt` and `TranslationCandidate`; only `UsageReconciler` and `ReconcileService` write accounting events; network APIs stay inside `adapter.out.*` (already enforced); `adapter.out.mock` uses no network API.

### D2 — Immutable execution context and persisted settings

`ExecutionContextBuilder` runs the M4 `RequestBuilder` once at `run start` and stores the result with the run: the ordered requests (request IDs), the item-to-request and key-to-effective-input mappings, and each item's frozen transmitted hints and glossary entries. The context is immutable; nothing later rewrites it. Request IDs and payload digests are therefore identical to M4's, so the `DispatchGate` finds a request by its ID from the context without rebuilding the plan (dispatch-authorization "Payload provenance", "Targeted current authorization").

The run also persists the **complete effective provider settings without credentials** (the parsed, redacted settings record, canonically encoded with every default resolved), not only their fingerprint, plus the provider contract version, the context digest and the plan's pinned pricing profile binding. On resume the executor re-derives the fingerprint from the stored settings and verifies it against the stored fingerprint, and re-checks the contract version, context digest and pricing before dispatching (run-execution "Reproducible effective settings"). The context JSON binds the canonical settings content digest, settings fingerprint and full provider contract; the verifier rejects tampered or non-canonical settings content, a fingerprint that does not re-derive from the stored content, a context content plan binding that differs from the run/plan, or changed canonical pricing content. The original pricing profile file digest (`profile_sha256`) and the canonical profile content digest are distinct values: the plan definition pins the file digest and stores canonical `profile_json`, and the context binds both. Per-request processing reads the immutable indexed context mappings, never rebuilding the plan or context.

*Alternative rejected:* rebuilding per authorization (M4) — quadratic. *Alternative rejected:* persisting only the fingerprint — resume could not reconstruct the exact request limits and timeouts.

### D3 — Work items, complete accounting and state machines

One work item per provider request (`DISPATCH`), one per `MEMORY` item (`APPLY`), and one per oversized or blocked provider item (`OVERSIZED`, `BLOCKED`), in plan order. `UNMATCHED` items (memory-only plans) are recorded. The categories are disjoint: a provider request covering several plan items is one work item listing all of them, and every scheduled plan item maps to exactly one work item or unmatched record, so the report reconciles scheduled = dispatched + applied + oversized + blocked + unmatched + failed (run-execution "Work items from the execution context").

State transitions (terminal states in bold):

| WorkItem | |
|---|---|
| `PENDING` → `IN_FLIGHT` | pre-dispatch commit |
| `IN_FLIGHT` → **`SUCCEEDED`** / **`FAILED`** / `UNRESOLVED` / **`STALE`** | post-response commit |
| `IN_FLIGHT` → `RETRY_WAIT` | retryable outcome with retries remaining |
| `RETRY_WAIT` → `IN_FLIGHT` (new attempt) / **`FAILED`** (limit) | retry dispatch or limit |
| `UNRESOLVED` → **`FAILED`** | owner reconciliation; no translation result |

| Attempt | |
|---|---|
| `IN_FLIGHT` → **`SUCCEEDED`** / **`FAILED`** / `RETRYABLE` / **`UNRESOLVED`** | outcome persisted |
| new attempt per retry | single use applies to the attempt, not the request ID |

| Run | |
|---|---|
| `ACTIVE` → **`COMPLETED`** | every work item terminal, no unresolved charge |
| `ACTIVE` → **`UNRESOLVED`** | work ends with a held charge |

A `RETRYABLE` attempt places its work item in `RETRY_WAIT` without terminating it (run-execution "Work item and attempt states").

### D4 — Run state machine

Run states `ACTIVE`, `COMPLETED`, `UNRESOLVED`. `run start` refuses a plan whose `PROVIDER` items are not `ELIGIBLE` (snapshot right not `PERMITTED`); a memory-only plan runs locally with no dispatch (cli-contract "Run start refuses a non-dispatchable plan"). Each attempt transitions its work item within the two transactions of D5; the run's own state is derived from its work items and the ledger, and the terminal `COMPLETED`/`UNRESOLVED` decision is committed when work ends. `COMPLETED` does not imply all items succeeded. A crash mid-run leaves the run `ACTIVE` with committed `IN_FLIGHT` attempts, which `run resume` reconciles.

### D5 — Atomic transaction boundaries

Two short transactions per external operation, strictly outside HTTP:

1. **Pre-dispatch.** Atomically: consume the reservation estimate, commit the `Attempt` (`IN_FLIGHT`) with its request ID and reservation ID, and transition the work item `PENDING` → `IN_FLIGHT`. Only then may a byte be sent.
2. **Post-response.** Atomically: record the outcome, append the usage and accounting events, reconcile the reservation (D6), insert the candidate(s) and the selection, and transition the work item according to the outcome (`SUCCEEDED`, `FAILED`, `UNRESOLVED` or `RETRY_WAIT`).

Crash matrix (run-execution "Crash recovery on both sides of persistence"):

| Crash point | On resume |
|---|---|
| Before the pre-dispatch transaction commits | work item stays `PENDING`; nothing was sent; dispatch normally |
| After it commits, before/after send, before outcome | attempt `IN_FLIGHT`; not re-dispatched; reconciled by request ID (D6) |
| After the post-response transaction commits | work item in its post-outcome state: terminal and skipped, or `RETRY_WAIT` and retried after its delay |

The in-memory `PermitRegistry` still enforces single use within a process; the committed `Attempt` plus reconciliation enforces it across restarts (dispatch-authorization "Single-use permits").

### D6 — Reservation ledger, reconciliation and accounting

`ReservationLedger` is a persistent SQLite port. A reservation is scoped to plan ID + digest, provider, operation and currency, and holds four balances — `available`, `outstanding`, `settled`, `unresolved` — related by `available = budget − settled − outstanding − unresolved`; `outstanding`, `settled` and `unresolved` are non-negative and `available` may go negative when settled cost exceeds the budget (budget-accounting "Ledger balances without double counting"). `run start` seeds one reservation from `--budget <CUR>:<amount>`.

Every change is an immutable `AccountingEvent` (`RESERVE`, `RELEASE`, `SETTLE`, `HOLD`, `RESOLVE`) with amount, attempt, reason and provenance; the four balances are a transactional materialized projection of those events, updated in the same caller-owned transaction as each append. Financial operations read the projection and index-selected attempt events only; full replay and projection-integrity checks run at a recovery or audit boundary. Settlement pricing comes only from the published plan's stored profile, bound to the run's profile digest and redacted provider settings model; outcome provider, request ID, contract version and settings fingerprint are checked against the persisted run/attempt binding before any mutation. Identical outcome replay returns the recorded result; conflicting outcome, usage, billing certainty or pricing input is refused, and later owner reconciliation stays separate from original outcome accounting (budget-accounting "Immutable events, projected balances", "Consistent outcome replay").

Settled cost is computed only from provider usage fields (budget-accounting "Cost from provider usage"):

| Provider | Sufficient fields | Cost |
|---|---|---|
| DeepL | `billed_characters` (non-negative integer) | characters × `CHARACTER` price per million |
| OpenAI | total input tokens (including cached) and total output tokens (including reasoning) | total input × input price + total output × output price; cached tokens preserved separately |

The M3 price profile has no cached-input price, so cached tokens are priced at the input price; the profile format is not extended. The computed cost is labeled a conservative pinned-profile estimate, never a bill. Missing or invalid fields give `UNKNOWN`, never zero. Reconciliation after each outcome:

| Billing certainty | Ledger action |
|---|---|
| `NOT_TRANSMITTED` | release the reserve to `available` |
| `USAGE_REPORTED` | settle the reported cost; release `reserve − cost` to `available` |
| `UNKNOWN` | move the reserve to `unresolved` |

An overage (cost > reserve) reduces `available`, which may become negative; the full settled cost is recorded, never truncated, and dispatch is refused whenever `available` is less than the request's estimate (budget-accounting "Overages reduce available budget"). An `AMBIGUOUS` operation is never retried (budget-accounting "No blind retry of ambiguous operations"): the run records provider request and trace IDs; only where a provider exposes a confirmable past operation (a DeepL glossary re-lookup) does it reconcile automatically, otherwise the charge stays unresolved for the owner. Trace IDs are never assumed to make a result retrievable.

The owner reconciles each unresolved attempt via `run reconcile` (D12) with a required non-empty reason, settling an amount or releasing the hold; a settlement below the held amount releases the remainder, one above it accounts for the overage, and a conflicting repeated decision is refused (budget-accounting "Owner reconciliation of unresolved charges"). This is financial settlement only, never a fabricated translation.

*Alternative rejected:* releasing the full estimate on every `UNKNOWN` outcome — silently overspends. *Alternative rejected:* treating reported usage as a bill — it is provider-reported, not a bill.

### D7 — Concurrency and scheduling

`WorkScheduler` keeps at most `--concurrency` requests in flight (bounded semaphore), dispatching in plan order. Validated defaults and limits: `--concurrency` default 4, range 1–16; `--max-attempts` default 3, range 1–10. Concurrency bounds HTTP only; workspace writes stay serialized short transactions, so no SQLite contention arises and no transaction spans a request (workspace-storage "Run writes in grouped short transactions").

### D8 — Candidate and selection persistence

`translation_candidate` rows are immutable and content-addressed by a candidate ID. Provenance per run-execution "Candidate persistence and provenance": plan ID + digest, run ID, work-item position, origin (`MEMORY`, `MOCK`, `PROVIDER`), effective input ID, unit ID, snapshot + row key, target text, quality state, created time. A `PROVIDER`/`MOCK` candidate also carries attempt, request ID, provider + contract version, settings fingerprint and model/model type; a `MEMORY` candidate carries its evidence IDs and stores those external fields NULL. Quality states: `MACHINE_TRANSLATED` for provider or mock results, `IMPORTED_UNVERIFIED` for reused `MEMORY` forms (original evidence quality preserved), `FAILED` for no valid result. Candidates are immutable, so staleness is a derived status or append-only event; execution states stay separate from quality states. `MOCK` origin keeps mock output explicitly distinct from real translations. `active_translation` keeps an append-only selection history per (snapshot, row key, target language); selecting never writes `source_rubric.supplied_ru`. `run rollback` restores the selection immediately preceding the selection being reverted and refuses to overwrite a selection made by a later run.

### D9 — Retry policy

Retry is decided by outcome classification, not billing certainty alone (run-execution "Retry decision matrix"):

| Outcome | Retry | Notes |
|---|---|---|
| `RATE_LIMITED` | yes, after `Retry-After` | transient refusal |
| `NOT_SENT` transient (connection refused, timeout before send) | yes, bounded | `NOT_TRANSMITTED` |
| `NOT_SENT` permanent (gate/authorization/config refusal) | no | `NO_OPT_IN`, `NO_CREDENTIAL`, `PRICE_PROFILE_MISMATCH`, `EXTERNAL_PROCESSING_NOT_PERMITTED`, `AUTHORIZATION_STALE`, `PLAN_DIGEST_MISMATCH`, `UNKNOWN_REQUEST`, `COST_UNKNOWN`, `COST_OVERFLOW`, `RESERVATION_*`, `TRANSPORT_UNSAFE`, `UNTRUSTED_DESTINATION` |
| `INVALID_OUTPUT` | no (by default) | may be billed; off in M5 |
| `REJECTED` | no | permanent refusal |
| `QUOTA_EXHAUSTED` | no | until owner acts |
| `AMBIGUOUS` | no, without reconciliation | reconcile by request ID first |

Retries are bounded by `--max-attempts` (default 3), with exponential backoff (base 2, capped at 60 s) and full jitter, honoring `Retry-After`. Each attempt persists its sequence, retry count, scheduled retry time and the retry-policy identity; resume continues from persisted state and never resets the limit (run-execution "Retry state persists across restarts"). Single use applies to the attempt, not permanently to the request ID: each retry is a new attempt with a new permit and a fresh reservation, and a `RATE_LIMITED` retry leaves any previous unknown charge held.

### D10 — Persistent glossary reconciliation

A `glossary_resolution` table keyed by the entry-set content digest (`deepl-glossary-v2`) records whether the derived name is claimed and, once verified, the glossary ID, content digest and verification time. Every glossary operation — lookup, entry retrieval and creation — has its own attempt identity and checkpoint (deepl-provider "Glossary operation attempts"). `GlossaryResolver` persists the creation intent and unresolved claim **before** the POST, in the operation's pre-dispatch transaction, and persists a verified ID on success. A crash after the POST but before the outcome leaves the claim persisted, so resume reconciles by a lookup under new permits and never recreates. A `4xx` refusal is not claimed, so a later run may create again. Glossary resolution is a dependency of a translation work item, not its completion: a successful lookup, entry retrieval or creation does not transition the translation work item to a terminal state (run-execution "Uniform rules and attempt identity for every external operation").

### D11 — Schema (V005)

`V005__execution.sql` adds:

| Table | Key | Contents and invariants |
|---|---|---|
| `translation_run` | `run_id` (`AUTOINCREMENT`) | `plan_id` (FK to a published plan matching the digest), plan digest, provider, `settings_json` (full effective settings, no credentials) and `settings_fingerprint`, contract version, `status` (`STAGING`/`PUBLISHED` visibility) and `state` (`ACTIVE`/`COMPLETED`/`UNRESOLVED`), `concurrency`, `max_attempts`, retry-policy identity, pinned memory revision and glossary version, nullable `profile_digest`, `context_json` and `context_digest`, `created_at` |
| `work_item` | `(run_id, position)` | kind, request ID or effective input ID, state, terminal reason; staged only — inserts/deletes on a published run are rejected by triggers, and identity fields (`run_id`, `position`, `kind`, `target_id`) are immutable after publication while execution state may change |
| `translation_attempt` | `(run_id, position, seq)` unique with `operation` | state, operation, request ID, operation-specific contract version, settings fingerprint, prepared-payload digest, reservation ID + reserved amount, outcome, billing certainty, retry count, next retry time, provider trace/request IDs, timestamps; identity `(run_id, position, sequence, operation)` |
| `translation_candidate` | `candidate_id` | origin (`MEMORY`/`MOCK`/`PROVIDER`), nullable external provenance, evidence IDs for `MEMORY`, quality including `IMPORTED_UNVERIFIED`; immutable; origin/field CHECKs; attempt FK for external candidates |
| `active_translation` | `(snapshot_id, row_key, target_language, seq)` | integer candidate ID or null (revert); append-only |
| `usage_event` | `(run_id, seq)` | attempt reference (`position`, `attempt_sequence`, `operation` FK), unique per attempt identity, request ID, provider, contract version, fingerprint, reserved estimate, reported usage or `UNKNOWN`, billing certainty, outcome, currency, trace IDs; append-only |
| `accounting_event` | `(reservation_id, seq)` | `reservation_id` text FK, kind (`RESERVE`, `RELEASE`, `SETTLE`, `HOLD`, `RESOLVE`), amount minor units, attempt reference FK, reason; append-only, one event per attempt and kind, with currency and attempt-binding enforced by triggers |
| `budget_reservation` | `reservation_id` (text) | scope, currency, `budget_minor`; `accounting_event` remains the financial source of truth |
| `budget_ledger_projection` | `reservation_id` (text) | materialized `outstanding_minor`, `settled_minor`, `unresolved_minor`, `last_sequence`; updated in the same caller-owned transaction as each event append and replayable/verifiable from `accounting_event` at a recovery or audit boundary |
| `glossary_resolution` | `content_digest` | claimed flag, verified glossary ID + content digest + verification time, attempt reference |

Run creation stages the run (bound to the published plan and a verified execution context) and its work items in batches, then verifies the complete staged work-item membership and publishes the run together with its initial budget reservation (when one is seeded) in one short transaction; recovery deletes only `STAGING` run rows and their work items and preserves published runs. Work items can only be added to a staging run (enforced by `SqliteRunStore` and by triggers). Candidates, attempts, usage events, accounting events, selections and resolution rows are append-only. Monetary columns store exact scale-6 integer minor units as signed 64-bit `INTEGER` (never floating point), validated by `MoneyRules` at the domain and persistence boundaries; memory-only and mock runs need no pricing profile. An attempt's identity is `(run_id, work-item position, sequence, operation)`, unambiguous across translation and glossary operations; usage and accounting rows reference their attempt by foreign key.

### D12 — CLI

`run start --plan <id> --provider mock|deepl|openai [--settings <file>] [--concurrency <n>] [--max-attempts <n>] [--budget <CUR>:<amount>] [--opt-in <operations>] [--json]`. `--opt-in` names the operations it allows (`TRANSLATE`, `GLOSSARY_LOOKUP`, `GLOSSARY_ENTRIES`, `GLOSSARY_CREATE`); `GLOSSARY_CREATE` is allowed only when explicitly named, never implied by translation, and an opt-in is never persisted. `run resume --run <id> [--opt-in <operations>]` — required whenever the resume dispatches externally. `run reconcile --run <id> --attempt <id> --decision settle|release [--amount <CUR>:<amt>] --reason <text>`. `run status --run <id> [--jsonl]`, `run list`, `run rollback --run <id> [--row <key>]`. `run status` and `run list` are read-only and read no credential. Diagnostics are redacted per `diagnostic-logging`; amounts are decimal strings.

### D13 — Testing

- **Unit.** Execution-context immutability; work-item ordering and complete accounting; state transitions including `RETRY_WAIT`; the retry matrix (no `REJECTED`/`QUOTA_EXHAUSTED`/`AMBIGUOUS`/permanent-`NOT_SENT`/default-`INVALID_OUTPUT` retry; bounded transient retry); ledger balance arithmetic (reserve/release/settle/hold/resolve, overage driving `available` negative and a later release restoring it, idempotence); cost from usage fields (OpenAI cached tokens priced as input, missing/invalid → `UNKNOWN`); exact-decimal money; candidate provenance, derived staleness and quality states; selection history and the newer-run rollback guard.
- **Crash recovery (SQLite + WireMock).** Kill the process at each point of D5 and after a glossary POST before its outcome, and assert the resume matrix: no duplicate dispatch, no lost terminal work, `IN_FLIGHT` attempts reconciled and never resent, and a glossary claim never recreated.
- **Concurrency.** A bounded in-flight count under a slow stub; deterministic resume order; 16-thread reservation consumption (no over-reservation).
- **Reconciliation.** `AMBIGUOUS` translation held and reported; DeepL glossary creation reconciled by a later lookup; a `4xx` creation re-attemptable; owner `settle`/`release` with a required reason, a settlement below/above the held amount, and a conflicting repeated decision refused.
- **Resume.** Settings restored and fingerprint/contract/context/pricing verified; a fresh `--opt-in` required; retry counts never reset; concurrent process excluded by the lock.
- **Memory-only.** No HTTP, no reservation, no credential read; `MEMORY` evidence revalidated before apply; `UNMATCHED` recorded.
- **Redaction.** Debug logs and run output contain no source text, translation, glossary term or hint.
- **Offline evidence.** A `mock` run over the synthetic permitted plan fixture to completion, interrupted at a checkpoint and resumed; counts and balances recorded in the PR.

### D14 — Documentation

New `docs/execution.md` (run model, states, the two atomic transactions, the crash matrix, ledger balances and reconciliation, the retry matrix, glossary reconciliation). Updates to README (M5 status, `run` commands), `docs/architecture.md` (packages, run flow, ledger), `docs/domain-model.md` (Run/WorkItem/Attempt/UsageEvent/BudgetReservation/AccountingEvent), `docs/database-schema.md` (M5 tables), `docs/roadmap.md`, and `docs/translation-providers.md` (M5 reconciliation now delivered; remove the "belongs to M5" notes).

### D15 — Integration requirements recorded for groups 4 and 8

These requirements are recorded here from Group 3 and are not implemented prematurely in Group 3:

- **Operation-specific contract versions and settings fingerprints.** A DeepL translation operation and each DeepL glossary operation (`GLOSSARY_LOOKUP`, `GLOSSARY_ENTRIES`, `GLOSSARY_CREATE`) SHALL carry their own contract version and settings fingerprint binding where those differ from translation, including in attempts, outcomes, replay checks and glossary-resolution checkpoints.
- **Full attempt and prepared-payload binding.** Every persisted attempt SHALL bind its request ID, operation, contract version, settings fingerprint, prepared-payload digest and reservation identity; dispatch, outcome recording and recovery SHALL verify the full binding before transmitting or mutating state.
- **Outcome replay protection covering candidate persistence.** Repeated outcome handling SHALL remain idempotent and conflict-refusing for candidate rows, selection history and provenance, not only for usage and accounting events; an identical replay cannot create duplicate candidates and a conflicting replay cannot change persisted candidates or selections.
- **One financial source of truth when adapting the M4 reservation interface.** The Group 4 dispatch path SHALL adapt the M4 `application.provider.ReservationLedger` port to the persistent M5 accounting ledger so there is one financial source of truth; no parallel in-memory or separate balance path may authorize spend.
- **Projection verification at the appropriate recovery boundary.** The Group 4/5 recovery path SHALL run full ledger projection verification (and explicit rebuild when justified) at the recovery or audit boundary, not on every financial mutation; ordinary reserve/settle/hold/release operations continue to read the transactional projection and attempt-scoped events.

## Risks / Trade-offs

- **A run may pause with unresolved charges (ADR-007).** → Held balances and trace IDs are reported to the owner, and `run reconcile` settles or releases them; nothing is resent. No exactly-once billing is claimed.
- **Reconciliation by request ID is limited.** DeepL and OpenAI expose no documented "retrieve a past request" endpoint for translations. → Glossary creation is reconcilable by re-lookup; translation ambiguity stays unresolved and is surfaced for the owner. Trace IDs never imply retrievability.
- **The conservative reservation estimate over-holds budget.** → Unused reserve is released on every reconciled outcome, so a long run does not exhaust `available` on estimates alone.
- **Overages can exceed the seeded budget.** → `available` is reduced and may go negative; dispatch stops and the owner decides, with the full settled cost recorded, never truncated.
- **Concurrency multiplies in-flight ambiguous attempts.** → The concurrency bound, the single-writer ledger and per-attempt checkpoints keep each attempt independently reconcilable.
- **Persisting full settings could leak configuration.** → Credentials are never stored; only the redacted, parsed settings record is persisted, and fingerprints are re-derived and verified on resume.
- **Staleness is per-item, not global.** → Targeted revalidation and `STALE` candidate marking replace any global revision-gate; a deeper input-change audit is M6/M7.
- **SQLite is the only writer.** → Concurrency is HTTP-only; the workspace lock and short transactions keep writes serialized and crash-safe.
- **Fixture leakage.** → All fixtures are synthetic; Gitleaks and the existing no-real-data rules apply.

## Migration Plan

One additive migration (`V005__execution.sql`); no existing table changes. Rollback is reverting the change; the new tables are inert to earlier milestones. No data migration, no re-import.

## Open Questions

None. All decisions that would change the specs, the approach or the task breakdown are resolved above.
