# Proposal: execute-translation-runs (M5 Lite scope revision)

Milestone M5 — Implement resumable execution and budget accounting ([issue #4](https://github.com/denrzv/repertory-translator/issues/4)). Depends on M4 (#3, archived as `2026-12-14-add-translation-providers`).

**Scope revision.** The owner is prioritizing the shortest safe path to a first useful Russian translation over additional execution-engine capabilities. Groups 1–4 are implemented and accepted (including the Group 4 performance corrections in task 4.4). Groups 5–11 are reduced to M5 Lite; all retained working code stays in place and no broad rewrite is proposed.

## Why

M4 proved the provider adapters and the fail-closed dispatch gate offline, and Groups 1–4 added the persistent ledger, immutable execution context, atomic checkpointing and candidate persistence. What remains for a useful result is sequential execution, safe resume, local memory application, minimal run commands and a minimal JSONL export of successful translations. Concurrent scheduling, automatic retry, advanced rollback, remote glossary lifecycle and extra reporting are not needed for that first result and are deferred.

## What Changes

**Retained in M5 Lite**
- Sequential execution through the existing mock, DeepL and OpenAI adapters, one external operation at a time in plan order.
- Safe interruption and resume: deterministic plan order, completed work skipped, `IN_FLIGHT`/ambiguous attempts never re-dispatched, effective settings/contract/context/pricing verified, fresh explicit `--opt-in` for external work, single-run workspace ownership.
- Atomic pre-dispatch and post-response transactions outside HTTP, persistent reserve-before-dispatch ledger with four balances, no blind retry of ambiguous attempts, and state-safe replay protection.
- Local `MEMORY` application with current evidence validation and memory-only isolation (no HTTP, reservation or credential read).
- Immutable candidate persistence with basic provenance, append-only active selection, and supplied labels never overwritten.
- Minimal `run start`, `run resume`, `run status`, `run reconcile` and `run export` commands; `run export` writes deterministic JSONL of successful translation results only.
- Targeted authorization and bounded storage reads: the verified execution context is reused for the whole session; authorization reads only the request's plan items, relevant evidence and referenced active glossary entries; work items are read by identity with indexed state queries; selection-history queries are bounded by run and row.
- Offline end-to-end and crash-recovery verification on synthetic fixtures.

**Deferred to follow-up milestones (not M5 Lite; do not implement in this change)**
- **Concurrent scheduling:** bounded semaphore, `--concurrency`, in-flight concurrency tests (old task 5.1 concurrency).
- **Automatic retry/backoff machinery:** retry decision matrix, persisted retry scheduling, exponential backoff and jitter, `RATE_LIMITED` automatic retries (old task 7.1 and design D9). M5 Lite never retries automatically.
- **Advanced rollback and selection management:** `run rollback`, selection-history rollback guards and correction workflows (old task 6.3).
- **External DeepL glossary lifecycle and persistent reconciliation:** remote lookup, entry retrieval, creation, `glossary_resolution` reconciliation, per-glossary-operation attempts and `GLOSSARY_*` opt-ins (old group 8). M5 Lite explicitly disables external glossaries; a DeepL request that requires one stays refused rather than being sent without it or silently stripped.
- **Nonessential reporting features:** `run list`, per-item JSONL `run status --jsonl`, extended summaries and other reporting beyond minimal `run status --json` and successful-result export (parts of old group 9).

## Capabilities

### New Capabilities
- `run-execution`: the M5 Lite sequential resumable engine — immutable execution context, work items and attempts, deterministic resume and crash recovery, candidate persistence with basic provenance, memory-only isolation, stale-work isolation, single-run ownership, explicit external-glossary disabling and bounded execution reads.
- `budget-accounting`: the persistent reservation ledger and usage accounting — atomic reserve-before-dispatch, usage reconciliation, unresolved-charge handling, owner reconciliation and the no-blind-retry rule for ambiguous external operations (unchanged by the Lite reduction).

### Modified Capabilities
- `cli-contract`: root help and the reduced `run` command group (`start`, `resume`, `status`, `reconcile`, `export`) and minimal JSONL export of successful results.
- `workspace-storage`: M5 tables and V006 performance indexes, staging, short-transaction writes, recovery and bounded execution reads.
- `dispatch-authorization`: authorization from the immutable execution context with targeted current checks that read only required items, evidence and referenced glossary entries, and the persistent ledger as the single financial source of truth.

## Impact

- **Code.** Group 4 corrections reuse the verified context in `RunOrchestrator`, query only required plan items and active glossary entries in `PlanContextLoader`, read work items by identity and indexed state queries, and bound selection-history queries. No new runtime dependency, framework or generalized mechanism.
- **Storage.** Existing `V005__execution.sql` tables remain; `V006__execution_indexes.sql` adds two additive indexes for work-item state lookup and run-scoped selection history. Deferred tables/columns (`glossary_resolution`, retry columns, concurrency column) remain inert and unchanged.
- **Data and rights.** No change to recorded rights. The real Synthesis snapshot keeps `externalProcessing=UNKNOWN`, so no run may dispatch it. Default tests use synthetic fixtures, the mock provider and localhost WireMock only; no paid or live calls.
- **Docs.** Group 5+ documentation and commands are implemented only after this revised scope is approved; existing docs mentioning deferred behavior are not presented as delivered.

## Non-goals

- Remote semantic verification, repair prompts, quality checks and risk detection (M6); benchmarking or the Sleep pilot (M7); full JSONL+SQLite sidecars (M8, beyond the minimal successful-result JSONL export here); OOREP adapters (M9).
- Live translation of real repertory content; any change to recorded rights or source data.
- A request cache, provider-side billing guarantees, exactly-once billing (ADR-007), or automatic deletion/editing of remote DeepL glossaries.
- Any deferred follow-up capability listed above.
