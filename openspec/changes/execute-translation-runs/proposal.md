# Proposal: execute-translation-runs

Milestone M5 — Implement resumable execution and budget accounting ([issue #4](https://github.com/denrzv/repertory-translator/issues/4)). Depends on M4 (#3, archived as `2026-12-14-add-translation-providers`).

## Why

M4 proved the provider adapters and the fail-closed dispatch gate offline, but nothing can yet turn a stored plan into a run: there is no persisted run or work-item state, no durable budget reservation, no way to reconcile an `AMBIGUOUS` outcome, and no resume path. A translation run that can crash after a paid request is sent — leaving the local state behind — would either lose work or risk double-dispatch and double billing. M5 closes that gap with resumable execution and budget accounting.

## What Changes

- **Run and work-item state.** A persisted, resumable run over one immutable stored plan, with ordered work items, per-request attempts, a durable checkpoint, and deterministic resume. Work items are derived once from an immutable execution context built from the stored plan; resume skips completed items and isolates stale work.
- **Immutable execution context.** The executor materializes the plan's provider requests once (request IDs, item-to-request and key-to-effective-input mappings, the frozen effective inputs with their hints and glossary entries) and authorizes each request with targeted current-rights, evidence and glossary checks, instead of rebuilding the full request set and re-evaluating every hint per authorization.
- **Crash recovery.** Persistence happens in two atomic short transactions per operation, strictly outside HTTP calls: a pre-dispatch transaction (reserve + `IN_FLIGHT` attempt + work-item transition) and a post-response transaction (outcome + usage + reconciliation + candidates + selection). A crash at any point leaves a recoverable, non-duplicated state.
- **Budget accounting.** A persistent, scoped reservation ledger with four balances — `available`, `outstanding`, `settled`, `unresolved` — as a projection of immutable accounting events, where `available = budget − settled − outstanding − unresolved` and may go negative on overages, with actual cost never truncated. It reserves a conservative estimate atomically before dispatch, settles reported usage after, and holds unresolved charges. Ambiguous outcomes are reconciled by request ID — never blindly retried — and the owner settles or releases unresolved charges via `run reconcile`.
- **Candidate persistence and provenance.** Immutable translation candidates are recorded with complete provenance (run, attempt, request ID, provider, contract version, settings fingerprint, effective input, memory evidence, glossary version, quality state), and one active candidate per source row and target language, without overwriting supplied labels.
- **Bounded concurrency, retry limits and memory-only isolation.** A configured concurrency bound; an outcome-classification retry matrix with persisted counters, backoff and jitter, never reset on resume; memory-only plans and items never dispatch externally. The same reservation, permit, no-blind-retry and persistence guarantees apply to every external operation, including glossary operations.
- **Reproducible and authorized resume.** The run persists the complete effective provider settings (no credentials), and resume restores and verifies settings, contract versions, context and pricing, requires a fresh explicit opt-in for external work, and enforces single-run ownership.
- **Persistent glossary reconciliation.** DeepL glossary resolution state (the derived-name claim and the verified glossary) survives a restart, so an uncertain creation is reconciled by a later lookup instead of being recreated.
- **CLI.** A new `run` command group (`run start`, `run resume`, `run reconcile`, `run status`, `run list`, `run rollback`) with the same offline/JSON/output discipline as `plan` and `provider`.

## Capabilities

### New Capabilities
- `run-execution`: the resumable execution engine — immutable execution context, work items and attempts, bounded concurrency, deterministic resume, checkpointing and crash recovery, candidate persistence with complete provenance, retry limits, memory-only isolation, targeted correction and rollback.
- `budget-accounting`: the persistent reservation ledger and usage accounting — atomic reserve-before-dispatch, usage reconciliation, unresolved-charge handling, and the no-blind-retry rule for ambiguous external operations.

### Modified Capabilities
- `cli-contract`: root help and subcommand lists gain the `run` command group; new `run` subcommand output contract.
- `workspace-storage`: M5 tables (`translation_run`, `work_item`, `translation_attempt`, `translation_candidate`, `active_translation`, `usage_event`, `budget_reservation`, `glossary_resolution`) and their staging, batch-write and abandoned-work recovery rules.
- `dispatch-authorization`: authorization against the immutable execution context with targeted current checks, and the persistent reservation ledger replacing the in-memory test ledger.
- `deepl-provider`: persistent glossary reconciliation across processes, extending the in-process single-use claim.

## Impact

- **Code.** New `application.execution` (run orchestrator, execution-context builder, scheduler, resume/reconcile/rollback services), `application.accounting` (persistent reservation ledger, accounting events and reconciliation), `adapter.out.sqlite` implementations of the run and ledger repositories, and the `adapter.in.cli` `run` group. Reuses and adapts the M4 `RequestBuilder`, `DispatchGate`, `PermitRegistry` and `GlossaryResolver` (the gate consumes a persistent ledger and authorizes from the stored context; the resolver persists state and is checkpointed per operation). No new runtime dependency.
- **Storage.** One new migration (`V005__execution.sql`) adding the M5 tables, including the run's persisted settings and the append-only `accounting_event` ledger. Plans, source, memory and glossary rows stay immutable and unmodified.
- **Data and rights.** No change to recorded rights. The real Synthesis snapshot keeps `externalProcessing=UNKNOWN`, so no run can dispatch it. Default tests use the mock provider and WireMock stubs only; no paid or live calls.
- **Docs.** New `docs/execution.md`; updates to README, `docs/architecture.md` (packages, run flow), `docs/domain-model.md`, `docs/database-schema.md` (M5 tables), `docs/roadmap.md`, and `docs/translation-providers.md` (M5 reconciliation now delivered).

## Non-goals

- Remote semantic verification, repair prompts, quality checks and risk detection (M6); the run state machine reserves their slots but does not define their rules.
- Benchmarking providers or the Sleep pilot (M7); exports and sidecars (M8); OOREP adapters (M9).
- Live translation of real repertory content; any change to recorded rights or to source data.
- A request cache; provider-side billing guarantees; exactly-once billing (ADR-007: a run may pause with unresolved charges).
- Automatic deletion or editing of remote DeepL glossaries.
