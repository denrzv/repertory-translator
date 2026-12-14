# Tasks

## 1. Domain and storage schema

Prerequisite: none. Evidence: `domain.execution`, `domain.accounting` compile, `V005__execution.sql` migrates a fresh workspace and records its checksum.

- [x] 1.1 Add `domain.execution` value types: `Run` (plan ID + digest, provider, full redacted settings + fingerprint, contract version, concurrency, max attempts, retry-policy identity, pinned memory revision and glossary version, nullable profile digest, state), `RunState`, `WorkItem` (`DISPATCH`, `APPLY`, `BLOCKED`, `OVERSIZED`, `UNMATCHED`, state), `WorkItemKind`, `WorkItemState`, `Attempt` (sequence, state, operation, request ID, reservation ID + reserved amount, outcome, billing certainty, retry count, next retry time, provider trace/request IDs), `AttemptState`, `AttemptRef`, `ExecutionContext` (immutable, digest-verified), `CandidateOrigin`, `CandidateQuality`, `TranslationCandidate` (immutable provenance, external vs `MEMORY`) and `ActiveSelection`. Verify with unit tests for equality, immutability, `toString` never containing source or translation text, digest verification, and `MEMORY` candidates without fabricated external identifiers.
- [x] 1.2 Add `domain.accounting` value types: `BudgetReservationView` (four balances `available`, `outstanding`, `settled`, `unresolved`), `AccountingEvent` (`RESERVE`, `RELEASE`, `SETTLE`, `HOLD`, `RESOLVE`), `UsageEvent`, `UnresolvedCharge`, and `MoneyRules`, reusing exact `domain.estimate.Money` (scale-6, no floating point). Verify with unit tests for balance arithmetic, overage driving `available` negative without truncating settled cost, mixed-currency rejection, signed-64-bit overflow rejection and exact minor-unit conversion at the domain and persistence boundaries (budget-accounting "Ledger balances without double counting", design D6/D11).
- [x] 1.3 Add migration `V005__execution.sql` with the tables of design D11: `translation_run` (with `settings_json`, nullable `profile_digest`), `work_item` (staging-only triggers), `translation_attempt` (retry count, operation, unique attempt identity), `translation_candidate` (origin, nullable external provenance, `IMPORTED_UNVERIFIED`), `active_translation`, `usage_event` and `accounting_event` (attempt FK), `budget_reservation`, `glossary_resolution`, with foreign keys, append-only columns and the run `STAGING`/`PUBLISHED` status. Verify with SQLite tests that the migration applies once, records its checksum, applies as a fresh V005 and as an upgrade from V004, triggers reject new work items on published runs, foreign keys reject orphaned usage/accounting rows, and attempt identity is unique (workspace-storage "Versioned schema migrations", "Enforced referential integrity").
- [x] 1.4 Add the read/write repository ports (`RunRepository`, `CandidateRepository`, persistent `ReservationLedger`) and the `SqliteRunStore` implementation with bounded-batch writes, published-plan/context verification and `STAGING` run recovery. **Implemented foundation:** the three ports and the `SqliteRunStore` run store with staging, publication and recovery. **Deferred:** the complete SQLite `ReservationLedger` implementation is owned by task 2.1, and the SQLite `CandidateRepository` implementation by task 6.1. Verify that a killed `run start` leaves no visible run, the next mutating command removes the staging rows, and recovery preserves published runs (workspace-storage "Unified recovery of abandoned work").

## 2. Reservation ledger and accounting

Prerequisite: group 1. Evidence: the persistent ledger keeps four consistent balances, survives a restart, and reconciles every outcome idempotently.

- [ ] 2.1 Implement the persistent `ReservationLedger` port added in 1.4 (its SQLite implementation is deferred here) with the four balances as a projection of immutable `accounting_event` rows: create a reservation from `--budget <CUR>:<amount>` and consume a conservative estimate atomically under concurrent readers. Verify with SQLite tests for "Reservation survives a restart", "Reservation exhausted before dispatch", "Balances reconcile to the total" and a 16-thread consume that never exceeds `available` (dispatch-authorization "Scoped, atomic budget reservation", budget-accounting "Reserve before dispatch").
- [ ] 2.2 Implement `UsageReconciler` per design D6: release on `NOT_TRANSMITTED`, settle reported cost and release `reserve − cost` on `USAGE_REPORTED`, hold on `UNKNOWN`, and reduce `available` on an overage, which may go negative. Verify with "Unused reservation released on a refusal", "Reported usage reconciled", "Overage drives available negative and blocks dispatch", "A later release restores available", and "Reconcile twice" (idempotent, no second event).
- [ ] 2.3 Compute settled cost only from provider usage fields per design D6 (OpenAI cached tokens priced as input and preserved separately) and record one immutable `usage_event` per outcome. Verify with "OpenAI cached tokens priced as input", "Missing usage is not zero", "Usage event recorded with trace IDs", and that a second reconciliation appends no second event (budget-accounting "Cost from provider usage", "Usage and accounting events").
- [ ] 2.4 Implement the owner reconciliation operation per design D6/D12: settle an amount or release the hold with a required non-empty reason, releasing the remainder on a below-hold settlement and accounting the overage above it; validate currency, amount and attempt identity; refuse conflicting repeated decisions. Verify with "Owner settles an unresolved charge", "Owner settles below the held amount", "Owner settles above the held amount" and "Conflicting repeated decision refused" (budget-accounting "Owner reconciliation of unresolved charges").

## 3. Execution context and work items

Prerequisite: group 1. Evidence: the context is built once and stable under later workspace changes; every scheduled item is accounted for.

- [ ] 3.1 Implement `ExecutionContextBuilder` (design D2) reusing M4 `RequestBuilder`, storing the ordered requests, mappings, frozen hints/glossary entries, and persisting the full effective settings without credentials. Verify with "Context unchanged by a later glossary change" and that rebuilding twice yields identical request IDs and digests (translation-providers "Deterministic request IDs").
- [ ] 3.2 Derive work items from the context in disjoint categories: one per provider request (covering all its plan items), per `MEMORY` item, and per oversized or blocked provider item, in plan order; record `UNMATCHED` items. Verify with "Work items in plan order", "A request covering several items is one work item" and "Oversized item becomes a work item" so scheduled equals dispatched + applied + oversized + blocked + unmatched (run-execution "Work items from the execution context").
- [ ] 3.3 Add ArchUnit rules (design D1) that only `RunOrchestrator` constructs `Attempt` and `TranslationCandidate`, only `UsageReconciler` and `ReconcileService` write accounting events, and the mock uses no network API. Verify with a non-vacuity architecture test.

## 4. Orchestrator and atomic checkpointing

Prerequisite: groups 1–3. Evidence: each operation commits one pre-dispatch and one post-response transaction, never spanning HTTP.

- [ ] 4.1 Implement `RunOrchestrator.run start`: validate the plan (digest, dispatchable) per cli-contract "Run start refuses a non-dispatchable plan", create the run, context, work items and reservation, and publish in one short transaction. Verify with "Unknown plan", "Stale plan digest" and "Unpermitted plan refused".
- [ ] 4.2 Implement the two atomic transactions (design D5): the pre-dispatch transaction (reserve + `IN_FLIGHT` attempt + work-item transition) and the post-response transaction (outcome + usage/accounting events + reconciliation + candidates + selection + an outcome-driven work-item transition). Verify with "Pre-dispatch transaction is atomic", "Post-response transaction is atomic" and a test that no HTTP byte is sent before the pre-dispatch transaction commits.
- [ ] 4.3 Verify completion semantics: the run reaches `COMPLETED` only when every work item is terminal and no charge is unresolved, and a `COMPLETED` run may contain `FAILED` items (run-execution "Run states").

## 5. Concurrency and resume

Prerequisite: group 4. Evidence: a bounded in-flight count, deterministic resume, settings restore, fresh opt-in, and crash recovery at every D5 point.

- [ ] 5.1 Implement `WorkScheduler` with a bounded in-flight semaphore (`--concurrency`, default 4, range 1–16), plan-order dispatch and serialized short transactions. Verify with a slow stub that at no moment are more than the bound requests in flight and the run records the bound (run-execution "Bounded concurrency").
- [ ] 5.2 Implement `ResumeService`: process non-terminal items in plan order, skip terminal items, refuse to re-dispatch `IN_FLIGHT` attempts, restore and verify settings/contract/context/pricing, require a fresh `--opt-in` for external work, and continue from persisted retry counts. Verify with "Completed work skipped on resume", "Ambiguous request is not retried on resume", "Settings restored and verified on resume", "Resume requires a fresh opt-in" and "Retry limit not reset on resume".
- [ ] 5.3 Enforce single-run ownership: mutating run commands hold the workspace lock for the run's duration and refuse a second process. Verify with "Concurrent process excluded" (run-execution "Single-run ownership").
- [ ] 5.4 Test crash recovery at every point of design D5 (kill before the pre-dispatch commit, after it, after the post-response commit) with SQLite + WireMock: assert no duplicate dispatch, no lost terminal work, and `IN_FLIGHT` attempts reconciled, never resent (run-execution "Crash recovery on both sides of persistence").

## 6. Candidates, provenance, selection and rollback

Prerequisite: group 4. Evidence: candidates carry full provenance and quality states; the supplied label is never overwritten; rollback guards newer selections.

- [ ] 6.1 Persist immutable `translation_candidate` rows (implementing `CandidateRepository` in SQLite, deferred from task 1.4) with the provenance fields of run-execution "Candidate persistence and provenance", record creation quality states per design D8, derive staleness without mutating the candidate, keep reused `MEMORY` evidence quality unchanged and use `MOCK` origin for mock output. Verify with "Candidate provenance recorded", "Memory candidate has no external identifiers", "Memory candidate preserves evidence quality", "Staleness is derived, not a mutation" and "Mock output stays distinguishable".
- [ ] 6.2 Implement active-candidate selection as an append-only `active_translation` history per (snapshot, row key, target language), never writing `source_rubric.supplied_ru`. Verify with "Supplied label preserved by a run" and that the selection history is byte-stable across re-runs.
- [ ] 6.3 Implement `run rollback` (design D8) restoring the immediately preceding selection, or none, by appending to history, refusing to overwrite a selection made by a later run. Verify with "Rollback preserves history" and "Rollback refuses to overwrite a newer run's selection".

## 7. Retry policy, memory revalidation and memory-only isolation

Prerequisite: group 4. Evidence: the retry matrix is enforced with persisted counters; memory items are revalidated; memory-only runs stay offline.

- [ ] 7.1 Implement the retry matrix (design D9): retry `RATE_LIMITED` after its delay and transient `NOT_SENT`, each retry as a new attempt with a new permit and fresh reservation while a prior unknown charge stays held; do not retry `INVALID_OUTPUT` by default; never retry `REJECTED`, `QUOTA_EXHAUSTED`, permanent `NOT_SENT` refusals or `AMBIGUOUS` without reconciliation; persist counters, retry times and policy identity. Verify with "Rejected request is not retried", "Permanent refusal is not retried", "Invalid output is not retried by default", "Rate-limited retry reserves fresh while the charge stays held", "Known rejection differs from unknown execution", "Transient retry bounded", "Retry-wait does not terminate the work item", "Retry limit reached terminates the work item" and "Retry limit not reset on resume".
- [ ] 7.2 Revalidate `MEMORY` evidence before local apply (activity, reuse scope, quality) per run-execution "Memory evidence revalidated before local apply", and mark completed candidates `STALE` per "Stale work isolated on resume". Verify with "Rejected evidence blocks local apply" and "A stale item is blocked, not redone".
- [ ] 7.3 Enforce memory-only isolation: apply `MEMORY` locally, record `UNMATCHED`, no external dispatch, reservation or credential read. Verify with "Memory-only run stays offline" in an environment with no credentials and no network beyond loopback.

## 8. Persistent glossary reconciliation

Prerequisite: group 4 and the M4 `GlossaryResolver`. Evidence: every glossary operation has an attempt identity; a claim persisted before the POST is reconciled by lookup across runs, never recreated.

- [ ] 8.1 Persist `glossary_resolution` state (design D10) keyed by the entry-set content digest, and give each glossary operation its own attempt identity and checkpoint. Verify with "Verified glossary reused across runs" (re-verified before reuse) and "Glossary operation has its own attempt".
- [ ] 8.2 Persist the creation intent and claim before the POST in the pre-dispatch transaction, and on resume reconcile an uncertain creation by a lookup under new permits, without a glossary success completing the parent translation work item or an uncertain creation creating a financial charge. Verify with "Creation claim persisted before the POST", "Crash after POST, before outcome, never recreates", "Uncertain creation reconciled by a later lookup", "Uncertain glossary creation creates no charge", "No glossary found leaves the set unresolved", "Glossary success does not complete the translation work item" and "Refused creation may be attempted again in a later run".

## 9. CLI run group

Prerequisite: groups 4, 6 and 7. Evidence: every `run` subcommand behaves as the cli-contract delta specifies, offline and redacted.

- [ ] 9.1 Add the `run` CLI group (`start`, `resume`, `reconcile`, `status`, `list`, `rollback`) with `--json`/`--jsonl`, decimal-string amounts, redacted diagnostics, and registration in the root help. Verify with "Run group help", "Root help lists subcommands", "Conflicting output options" and "Run status is read-only".
- [ ] 9.2 Add `run status`/`list` output (run state, counts by work-item state, the four ledger balances, unresolved charges with IDs) and `--jsonl` per work item, plus the `run reconcile` command. Verify with "JSON run status", "Settle requires an amount", "Reason is required" and "Reconcile records the decision", and that no `run status`/`list` invocation reads a credential or opens a connection.
- [ ] 9.3 Extend the offline-startup and network-isolation tests to the `run` group, and assert redaction: a run over synthetic data prints no source text, translation, glossary term or hint in logs or output. Verify with debug logging captured and sentinel labels absent.

## 10. Fixtures, documentation and evidence

Prerequisite: groups 1–9. Evidence: the documented commands run against the packaged JAR; fixtures are synthetic and clean under Gitleaks.

- [ ] 10.1 Add a synthetic permitted plan fixture with remedy links, grades and native IDs, and verify that no external payload carries remedy data or native source identifiers, while local `MEMORY` candidates still record their source-row provenance (translation-providers "Only label text is translated", run-execution "Candidate persistence and provenance").
- [ ] 10.2 Write `docs/execution.md` (run model, states, the two atomic transactions, the crash matrix, ledger balances and reconciliation, the retry matrix, glossary reconciliation) and update README, `docs/architecture.md`, `docs/domain-model.md`, `docs/database-schema.md`, `docs/roadmap.md` and `docs/translation-providers.md` (remove the "belongs to M5" notes). Verify every documented `run` command runs as written against the packaged JAR.
- [ ] 10.3 Record offline evidence: a `mock` run over the synthetic permitted plan to completion, and a second run interrupted at a checkpoint and resumed, with counts, the four ledger balances and the resume skip counts recorded for the PR.

## 11. Final verification

Prerequisite: all groups. Evidence: full build, strict validation and secret scan pass.

- [ ] 11.1 Run `openspec validate execute-translation-runs --strict`, `./mvnw -B -ntp clean verify` and `gitleaks git --redact .`. Confirm with `git ls-files` that no real data, workspace, settings file with keys or live output is tracked, and record the commands and results.

## Workflow follow-up

- Keep the change active for independent review on a draft pull request that references #4. Request a second-agent review.
- Archive with `openspec-archive-change` and sync the deltas only after review and owner approval; then rerun `openspec validate --all --strict` and `./mvnw -B verify`, and commit on the PR branch.
