# Design

## Context

See `proposal.md`. Groups 1–4 are implemented and accepted: domain values, persistent ledger, staged plans/runs, immutable execution context, work-item derivation, atomic pre-dispatch/post-response checkpoints, candidate/selection writes and fault-injection tests. This revision keeps that code and reduces the remaining delivery to **M5 Lite**: sequential execution, safe resume, local `MEMORY` application, minimal run commands and minimal successful-result JSONL export. Part 1 also corrects Group 4 performance defects without adding projection infrastructure.

## Goals / Non-Goals

**Goals**
- Shortest safe path from an approved plan to usable translated results, using existing provider adapters.
- Preserve atomic checkpoints, rights checks, budget safety, replay protection and no-blind-retry of ambiguous attempts.
- Reuse the verified context for an execution session and make authorization/storage reads bounded and indexed.
- Sequential execution only: one external operation in flight at a time.
- Exclusive workspace ownership and deterministic crash recovery.
- Immutable candidates with basic provenance and append-only active selection; supplied labels never overwritten.
- Minimal `run start`, `run resume`, `run status`, `run reconcile`, `run export`.

**Non-Goals (deferred to follow-up milestones)**
- Concurrent scheduling and bounded worker pools.
- Automatic retry/backoff/jitter machinery.
- `run rollback` and advanced selection management.
- External DeepL glossary lookup/entries/create lifecycle and persistent `glossary_resolution` reconciliation.
- Nonessential reporting (`run list`, per-item JSONL status, extended reports).

## Decisions

### D1 — Packages and existing ports

Keep the accepted package layout and Group 1–4 classes (`domain.execution`, `domain.accounting`, `application.execution`, `application.accounting`, `application.provider`, `adapter.out.sqlite`, later `adapter.in.cli`). Add only small methods to existing repositories/queries; no new abstraction layer, framework or generalized scheduler. `WorkScheduler` and `RollbackService` are not built in M5 Lite. A minimal export service/renderer is added with the `run export` CLI. ArchUnit rules from Groups 1–3 remain.

### D2 — Execution context and targeted authorization

`ExecutionContextBuilder` still builds the immutable context once at `run start` and stores canonical settings without credentials, contract, context digest and pricing bindings (existing Groups 3–4). During an execution session `RunOrchestrator` verifies the stored run/context/plan/settings/pricing once and reuses that verified object for every response; no context reload/deserialization per response.

`DispatchGate` authorizes from the frozen context, but current checks are actually targeted:
- `ProviderQueries.providerItems(planId, positions)` reads only the request's plan-item positions (indexed by plan/position); no full plan-item scan.
- Glossary approval checks only the entry IDs referenced by the loaded items via `activeGlossaryEntries(version, entryIds)`, not the full glossary history.
- Hint evidence is fetched only for the request's transmitted hints through `MemoryMatcher` key lookups at the latest published revision, as before. Changes in another request never block this one.

Full-plan loading remains only at `run start` (`requireDispatchable`) where whole-plan validation is the purpose.

### D3 — Work items, sequential execution and states

Work-item categories remain disjoint and complete (Groups 3–4). M5 Lite processes pending work in plan order, one operation at a time; no concurrent scheduler and no new concurrency option. Existing persisted `concurrency`/`max_attempts` columns remain for forward compatibility; Lite writes/uses sequential, non-retry semantics (concurrency 1, max attempts 1 at CLI integration). Work-item membership is derived once in the verified execution session and reused for local `MEMORY` application instead of being derived per item.

States:
- Work item: `PENDING` → `IN_FLIGHT` → `SUCCEEDED` / `FAILED` / `UNRESOLVED`; `STALE` for blocked pending work whose inputs changed; `UNMATCHED`/`APPLY` for memory-only/local work. `RETRY_WAIT` remains in schema/domain but Lite never schedules it.
- Attempt: `IN_FLIGHT` → `SUCCEEDED` / `FAILED` / `UNRESOLVED`.
- Run: `ACTIVE`, `COMPLETED`, `UNRESOLVED`. `COMPLETED` requires all work items terminal and no unresolved charge; `FAILED` items are allowed.

### D4 — Resume, ownership and crash recovery

Resume loads the session context once, verifies settings/fingerprint/contract/context/pricing, requires a fresh explicit `--opt-in` only for pending external work, processes non-terminal work in plan order, skips terminal items, and refuses to re-dispatch any `IN_FLIGHT` attempt. An ambiguous external attempt becomes `UNRESOLVED` with its request/trace IDs and its reserve held; resume never resends it. Mock runs are local: resume needs no opt-in, and an interrupted mock attempt recovers terminally as `FAILED` with reason `IN_FLIGHT_RECOVERY` without a financial hold. Mutating run commands (start, resume, reconcile) hold the workspace lock for the run duration and refuse a second process. Owner reconciliation atomically marks an unresolved attempt and its work item `FAILED` and recomputes run state, never creating a candidate.

Crash semantics remain the accepted two-transaction model:
- crash before pre-dispatch commit: item stays `PENDING`, nothing sent;
- crash after pre-dispatch commit: attempt `IN_FLIGHT`, never re-dispatched; resume reconciles (billable reserve held or mock terminally failed);
- crash after post-response commit: post-outcome state is durable, terminal items skipped.

### D5 — Atomic checkpoints, bounded storage reads and ledger

Each external operation still uses exactly two short transactions strictly outside HTTP: pre-dispatch (reserve + `IN_FLIGHT` attempt + work-item transition) and post-response (outcome + usage/accounting + reconciliation + candidates/selection + work-item transition + run state). Part 1 corrections:
- `RunOrchestrator` reuses the verified session object when persisting outcomes.
- Work items are read by identity (`workItem(runId, position)`); pending work is queried as `pendingDispatchWorkItems(runId)`; run-state checks use indexed `EXISTS` queries (`hasUnresolvedWorkItem`, `hasNonTerminalWorkItem`). No full work-item scan occurs after a response.
- Candidate queries stay bounded: duplicate candidate check is scoped to run/position/row; next selection sequence reads one row via the primary key; duplicate selection check is scoped by run/row using an index.
- `V006__execution_indexes.sql` adds `work_item_run_state_kind_position` and `active_translation_run_row`.

Persistent ledger, reserve/settle/hold/release/hold resolution, owner reconcile, four balances and projection verification at recovery/audit boundary remain exactly as accepted in Group 2 and Group 4 (one financial source of truth via `AttemptReservationLedger`).

### D6 — No automatic retry and disabled external glossaries

Automatic retry/backoff is deferred. Any non-success outcome except `AMBIGUOUS` terminates FAILED with its reason; `AMBIGUOUS` holds the reserve and marks an `UNRESOLVED` attempt/work item. No retry attempts, backoff or jitter are scheduled in M5 Lite. DeepL is the sole real MVP provider, mock is for offline tests, and the delivered OpenAI adapter stays dormant.

External DeepL glossaries are explicitly disabled in the Lite execution path:
- No `GLOSSARY_LOOKUP`, `GLOSSARY_ENTRIES` or `GLOSSARY_CREATE` external operations are dispatched; the `glossary_resolution` table stays inert.
- A DeepL request requiring an external glossary remains refused (`GLOSSARY_NOT_VERIFIED` / existing glossary-not-approved reasons), never sent without the glossary and without silently altering the approved request content. Local approved terms still follow the existing frozen context/request rules (for example OpenAI prompt terms); provider-side external glossary lifecycle is out of scope.
- No `--opt-in` operation beyond `TRANSLATE` is required or performed by M5 Lite.

### D7 — Candidates and minimal selection

Candidates remain immutable, content-addressed rows with basic provenance: plan ID/digest, run ID, work-item position, origin (`MEMORY`, `MOCK`, `PROVIDER`), effective input/unit, snapshot/row, target text, quality, created time, and for external results attempt/request/provider/contract/settings fingerprint/model. `MEMORY` candidates carry evidence IDs and no external identifiers and preserve evidence quality (`IMPORTED_UNVERIFIED`). `MOCK` stays distinguishable. `active_translation` remains append-only and never writes `source_rubric.supplied_ru`. No `run rollback` or advanced selection management is built.

### D8 — CLI and export

Minimal command group:
- `run start --plan <id> --provider mock|deepl [--settings <file>] [--budget <CUR>:<amount>] [--opt-in <operations>] [--json]` — starts and executes the first sequential pass under the workspace lock. Paid execution on a dispatchable plan requires settings, budget and translation-only opt-in before starting; OpenAI is refused as dormant; mock needs no budget or opt-in.
- `run resume --run <id> [--opt-in <operations>] [--json]` — holds the workspace lock; external pending work requires fresh opt-in, mock does not.
- `run status --run <id> [--json]` (read-only: state, scheduled items, candidate count, work-item counts, failures, four balances, unresolved charges and IDs/amounts)
- `run reconcile --run <id> --attempt <id> --decision settle|release [--amount <CUR>:<amt>] --reason <text> [--json]` — holds the workspace lock and atomically updates ledger, attempt, work item and run state without creating a translation result.
- `run export --run <id> --output <file> [--json]` — deterministic JSONL of successful candidates only, atomic no-overwrite write outside the workspace, no workspace mutation, summary with partial coverage and redistribution restriction count/notice.

`RunStatusService`/`RunQueries` provide read-only indexed status queries on a read-only connection; `JsonlRunExportWriter` reuses the atomic hard-link publication pattern. Deferred: `run list`, `run rollback`, `run status --jsonl`, extended reports. Diagnostics remain redacted; amounts are decimal strings.

### D9 — Schema (V005 retained + V006 indexes)

`V005__execution.sql` is unchanged. `V006__execution_indexes.sql` is additive and adds only the two performance indexes above. Deferred tables/columns (`glossary_resolution`, retry fields, concurrency fields) remain present but inert for M5 Lite; no migration is rewritten and no source/memory/glossary/plan row is changed.

## Risks / Trade-offs

- **Sequential runs are slower.** Acceptable for the first useful result; concurrency is a follow-up.
- **No automatic retry means transient failures need a later run/operator decision.** Safer than hidden retries and meets the no-blind-retry requirement.
- **External glossaries unavailable in Lite.** DeepL requests requiring a remote glossary stay blocked; plans without such glossary requirements remain usable, and local glossary terms for providers that accept them stay frozen in context.
- **A run may pause with unresolved charges (ADR-007).** Held balances are reported and resolved via `run reconcile`; nothing is resent.
- **Unused deferred schema remains.** It is inert and avoids a rewrite/migration churn; removing it is not worth the risk.
- **Fixture leakage.** All tests/fixtures are synthetic; Gitleaks and existing no-real-data rules apply.

## Migration Plan

`V006__execution_indexes.sql` applies automatically after V005; it only creates indexes. A workspace already at V005 upgrades without data changes. Rollback of the revision is reverting the change; V006 indexes and V005 tables are inert to earlier milestones.

## Open Questions

None for M5 Lite. Deferred items are deliberately not planned in this change until the owner schedules follow-up milestones.
