# Design

## Context

The [proposal](proposal.md) defines the scope and deferrals. The implementation uses the existing ports, SQLite workspace and provider gate. See the [operator guide](../../../docs/execution.md) for commands and recovery.

## Decisions

### D1 — Packages and existing ports

Keep orchestration in `application.execution`, accounting in `application.accounting` and immutable values in the corresponding domain packages. The CLI and SQLite adapters use the existing ports. ArchUnit enforces their boundaries.

### D2 — Execution context and targeted authorization

`ExecutionContextBuilder` builds the immutable context once at `run start` and stores canonical settings without credentials, contract, context digest and pricing bindings. During an execution session `RunOrchestrator` verifies the stored run/context/plan/settings/pricing once and reuses that verified object for every response; no context reload/deserialization per response.

`DispatchGate` authorizes from the frozen context, but current checks are targeted:
- `ProviderQueries.providerItems(planId, positions)` reads only the request's plan-item positions (indexed by plan/position); no full plan-item scan.
- Glossary approval checks only the entry IDs referenced by the loaded items via `activeGlossaryEntries(version, entryIds)`, not the full glossary history.
- Hint evidence is fetched only for the request's transmitted hints through `MemoryMatcher` key lookups at the latest published revision, as before. Changes in another request never block this one.

Full-plan loading remains only at `run start` (`requireDispatchable`) where whole-plan validation is the purpose.

### D3 — Work items, sequential execution and states

Derive disjoint work items from the frozen context once per session, including local memory applications. One operation at a time in plan order keeps ownership and recovery simple. Persist concurrency and maximum attempts as one. The run-execution requirements define states. `UNMATCHED` is a work-item kind and failure reason.

Translation and billing outcomes are independent. A fresh hold keeps the run unresolved, including at a zero price. Ordinary checkpoints use indexed state checks and ledger balances. At completion and owner reconciliation, check for a `HOLD` without a matching `RESOLVE` on the same attempt, so a zero balance cannot hide a charge. Replaying a recorded outcome does not recreate a hold.

### D4 — Resume, ownership and crash recovery

Hold the exclusive workspace lock across start, resume or reconciliation. Verify the frozen bindings before processing pending work. Require fresh translation-only opt-in for pending external dispatch. Skip terminal items. The two commits in D5 distinguish work safe to dispatch from a request that may already have reached the provider (ADR-007).

- Before the first commit the item remains pending.
- After the first commit, never resend an in-flight attempt. Hold the billable reserve for the owner. Fail an interrupted mock attempt locally with `IN_FLIGHT_RECOVERY`.
- After the second commit the outcome is durable. Preserve terminal states and candidates when settling charges. Only unresolved attempts and items transition to failed.

### D5 — Atomic checkpoints, bounded storage reads and ledger

Each external operation still uses exactly two short transactions strictly outside HTTP: pre-dispatch (reserve + `IN_FLIGHT` attempt + work-item transition) and post-response (outcome + usage/accounting + reconciliation + candidates/selection + work-item transition + run state). Local `MEMORY` application uses a local transaction after evidence revalidation. Storage access follows these bounds.
- `RunOrchestrator` reuses the verified session object when persisting outcomes.
- Work items are read by identity (`workItem(runId, position)`); pending work is queried as `pendingWorkItems(runId)`; run-state checks use indexed `EXISTS` queries (`hasUnresolvedWorkItem`, `hasNonTerminalWorkItem`, `hasOutstandingHold`). No full work-item scan occurs after a response.
- Candidate queries stay bounded: duplicate candidate check is scoped to run/position/row; next selection sequence reads one row via the primary key; duplicate selection check is scoped by run/row using an index.
- Export reads status and successful candidates in one read-only transaction via `RunQueries.exportData(runId)`.
- `V006__execution_indexes.sql` adds `work_item_run_state_kind_position` and `active_translation_run_row`.

Keep the existing `AttemptReservationLedger` and immutable accounting events. Check projections at recovery or audit boundaries. See budget-accounting for settlement and conflicting replay rules.

### D6 — No automatic retry and disabled external glossaries

No retries or remote glossary operations. Refuse DeepL requests requiring a remote glossary without silently stripping entries or changing the approved content. Keep `glossary_resolution` inert. Only translation is eligible for external opt-in.

### D7 — Candidates and minimal selection

Candidates remain immutable rows with basic provenance: plan ID/digest, run ID, work-item position, origin (`MEMORY`, `MOCK`, `PROVIDER`), effective input/unit, snapshot/row, target text, quality, created time, and for external results attempt/request/provider/contract/settings fingerprint/model. `MEMORY` candidates carry evidence IDs and no external identifiers and preserve evidence quality (`IMPORTED_UNVERIFIED`). `MOCK` stays distinguishable. `active_translation` remains append-only and never writes `source_rubric.supplied_ru`. No `run rollback` or advanced selection management is built.

### D8 — CLI and export

Follow cli-contract for the five commands. Notify the CLI of a published run before the first execution pass and flush its ID to redacted stderr. This supports recovery without a new listing command or a change to JSON stdout.

Each status or export call takes one short SQLite read transaction. Close it before writing the file so the writer is never blocked by output I/O. Use the existing atomic hard-link publication pattern and include the redistribution notice.

### D9 — Schema (V005 retained + V006 indexes)

`V005__execution.sql` is unchanged. `V006__execution_indexes.sql` is additive and adds only the two performance indexes above. Deferred tables/columns (`glossary_resolution`, retry fields, concurrency fields) remain present but inert for M5 Lite; no migration is rewritten and no source/memory/glossary/plan row is changed.

## Risks and migration

Sequential execution trades throughput for predictable recovery. A charge may require an explicit owner decision. No provider-side billing guarantee is assumed. Synthetic fixtures and Gitleaks guard against private data entering Git.

V006 applies after V005 without data changes. Retaining inert schema fields avoids rewriting migrations.
