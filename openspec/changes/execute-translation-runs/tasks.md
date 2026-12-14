# Tasks

## 1. Domain and storage schema

Prerequisite: none. Evidence: `domain.execution`, `domain.accounting` compile, `V005__execution.sql` migrates a fresh workspace and records its checksum.

- [ ] 1.1 Add `domain.execution` value types: `Run` (run ID, plan ID + digest, provider, settings fingerprint, concurrency, max attempts, pinned memory revision and glossary version, state), `RunState`, `WorkItem` (`DISPATCH`/`APPLY`, state), `WorkItemState`, `Attempt` (sequence, state, request ID, reservation ID, reserved amount, outcome, billing certainty, provider trace/request IDs), `AttemptState`, `ExecutionContext` (immutable: ordered requests with request IDs, item-to-request and key-to-effective-input mappings, frozen hints and glossary entries), `TranslationCandidate` (immutable provenance) and `ActiveSelection`. Verify with unit tests for equality, immutability and `toString` never containing source or translation text.
- [ ] 1.2 Add `domain.accounting` value types: `BudgetReservation` (scope, currency, total, unused, reserved), `UsageEvent`, `Reconciliation`, `UnresolvedCharge`, and an exact `Money` (scale-6 minor units, checked arithmetic, no floating point). Verify with unit tests for reserve/release arithmetic, overage and overflow (budget-accounting "Ledger integrity", design D6/D11).
- [ ] 1.3 Add migration `V005__execution.sql` with the tables of design D11: `translation_run`, `work_item`, `translation_attempt`, `translation_candidate`, `active_translation`, `usage_event`, `budget_reservation`, `glossary_resolution`, with foreign keys, append-only columns and the run `STAGING`/`PUBLISHED` status. Verify with SQLite tests that the migration applies once, records its checksum, and foreign keys reject orphaned rows (workspace-storage "Versioned schema migrations", "Enforced referential integrity").
- [ ] 1.4 Add the read/write repository ports (`RunRepository`, `CandidateRepository`, persistent `ReservationLedger`) and `adapter.out.sqlite` implementations with bounded-batch writes and `STAGING` run recovery. Verify that a killed `run start` leaves no visible run and the next mutating command removes the staging rows (workspace-storage "Unified recovery of abandoned work", "Run writes in short transactions").

## 2. Reservation ledger and reconciliation

Prerequisite: group 1. Evidence: the persistent ledger survives a restart and reconciles every outcome idempotently.

- [ ] 2.1 Implement the persistent `ReservationLedger`: create a reservation from `--budget <CUR>:<amount>`, scope it to plan + digest, provider and `TRANSLATE`, and consume a conservative estimate atomically under concurrent readers. Verify with SQLite tests for "Reservation survives a restart", "Reservation exhausted before dispatch" and a 16-thread consume that never exceeds the total (dispatch-authorization "Scoped, atomic budget reservation", budget-accounting "Reserve before dispatch").
- [ ] 2.2 Implement `UsageReconciler` per design D6: release on `NOT_TRANSMITTED`, release `reserved − reportedCost` (floored at 0, overage recorded) on `USAGE_REPORTED`, and hold on `UNKNOWN`. Verify with unit and SQLite tests for "Unused reservation released on a refusal", "Reported usage reconciled", the overage floor, and "Reconcile twice" (idempotent).
- [ ] 2.3 Record one immutable `usage_event` per outcome with the request ID, operation, provider, contract version, settings fingerprint, reserved estimate, reported usage or `UNKNOWN`, billing certainty, outcome, currency and trace IDs. Verify with "Usage event recorded with trace IDs" and that a second reconciliation appends no second event.

## 3. Execution context and work items

Prerequisite: group 1. Evidence: the context is built once and stable under later workspace changes; work items are in plan order.

- [ ] 3.1 Implement `ExecutionContextBuilder` (design D2) reusing M4 `RequestBuilder`, storing the ordered requests, mappings and frozen hints/glossary entries, and the pinned memory revision and glossary version. Verify with unit tests for "Context unchanged by a later glossary change" and that rebuilding twice yields identical request IDs and digests (translation-providers "Deterministic request IDs").
- [ ] 3.2 Derive work items from the context: one per provider request and one per `MEMORY` item, in plan order; record `UNMATCHED` items without creating work items. Verify with "Work items in plan order" over a plan fixture with both routes.
- [ ] 3.3 Add ArchUnit rules (design D1) that only `RunOrchestrator` constructs `Attempt` and `TranslationCandidate`, only `UsageReconciler` and `ReservationFactory` write the ledger, and the mock uses no network API. Verify with a non-vacuity architecture test.

## 4. Orchestrator and checkpointing

Prerequisite: groups 1–3. Evidence: a run checkpoints an `IN_FLIGHT` attempt before sending and commits outcomes after.

- [ ] 4.1 Implement `RunOrchestrator.run start`: validate the plan (digest, dispatchable) per cli-contract "Run start refuses a non-dispatchable plan", create the run, context and work items, seed the reservation, and publish in one short transaction. Verify with "Unknown plan", "Stale plan digest" and "Unpermitted plan refused".
- [ ] 4.2 Implement the two-phase write (design D5): commit the `Attempt` (`IN_FLIGHT`) with its request ID and reservation ID before any send, then dispatch through the existing gate/service. Verify with "Attempt persisted before the request leaves" and a test that asserts no HTTP byte is sent before the attempt transaction commits.
- [ ] 4.3 Persist the outcome, reconcile the reservation, and write candidates and selection in one short transaction after the response. Verify the run reaches `COMPLETED` only when every work item is terminal and no charge is unresolved (run-execution "Run states").

## 5. Concurrency and resume

Prerequisite: group 4. Evidence: a bounded in-flight count, deterministic resume, and crash recovery at every D5 point.

- [ ] 5.1 Implement `WorkScheduler` with a bounded in-flight semaphore (`--concurrency`), plan-order dispatch and serialized short transactions. Verify with a slow stub that at no moment are more than the bound requests in flight and the run records the bound (run-execution "Bounded concurrency").
- [ ] 5.2 Implement `ResumeService`: process non-terminal items in plan order, skip `SUCCEEDED` items without re-dispatch, and refuse to re-dispatch `IN_FLIGHT` attempts. Verify with "Completed work skipped on resume" and "Ambiguous request is not retried on resume".
- [ ] 5.3 Test crash recovery at every point of design D5 (kill before the attempt commit, after the attempt commit, after the outcome commit) with SQLite + WireMock: assert no duplicate dispatch, no lost `SUCCEEDED` work, and `IN_FLIGHT` attempts reconciled, never resent (run-execution "Crash recovery on both sides of persistence").
- [ ] 5.4 Implement stale-work isolation on resume (design D2/D9): when the memory revision or glossary version differs, mark pending items `STALE`, report the difference, and dispatch nothing. Verify with "Glossary change makes resume stale".

## 6. Candidates, provenance, selection and rollback

Prerequisite: group 4. Evidence: candidates carry full provenance; the supplied label is never overwritten; rollback appends to history.

- [ ] 6.1 Persist immutable `translation_candidate` rows with the provenance fields of run-execution "Candidate persistence and provenance". Verify with "Candidate provenance recorded" (plan, run, attempt, request IDs, contract version, fingerprint, effective input ID).
- [ ] 6.2 Implement active-candidate selection as an append-only `active_translation` history per (snapshot, row key, target language), never writing `source_rubric.supplied_ru`. Verify with "Supplied label preserved by a run" and that the selection history is byte-stable across re-runs.
- [ ] 6.3 Implement `run rollback` (design D8) reverting to an earlier candidate or to none by appending to history. Verify with "Rollback preserves history" and that both candidates and the supplied label are unchanged.

## 7. Retry policy and memory-only isolation

Prerequisite: group 4. Evidence: transient-only bounded retries; memory-only runs stay fully offline.

- [ ] 7.1 Implement the retry policy (design D9): retry only `RATE_LIMITED` (after its delay), `NOT_SENT` and policy-allowed `INVALID_OUTPUT`, bounded by `--max-attempts`, with backoff and jitter; never retry `REJECTED`, `QUOTA_EXHAUSTED` or `AMBIGUOUS` without reconciliation. Verify with "Rejected request is not retried" and "Transient retry bounded" against WireMock.
- [ ] 7.2 Enforce memory-only isolation: a memory-only run applies `MEMORY` items locally, records `UNMATCHED`, and performs no external dispatch, reservation or credential read. Verify with "Memory-only run stays offline" in an environment with no credentials and no network beyond loopback.

## 8. Persistent glossary reconciliation

Prerequisite: group 4 and the M4 `GlossaryResolver`. Evidence: a claimed entry set is reconciled by lookup across runs, never recreated; a `4xx` refusal is re-attemptable.

- [ ] 8.1 Persist `glossary_resolution` state (design D10) keyed by the entry-set content digest: the claimed flag and any verified glossary ID, content digest and verification time. Verify with "Verified glossary reused across runs" (re-verified before reuse).
- [ ] 8.2 Wire `GlossaryResolver` to the persisted state: persist the claim on any transmitted creation not definitively refused, and on resume reconcile an uncertain creation by a lookup under new permits. Verify with "Uncertain creation reconciled by a later lookup", "No glossary found leaves the set unresolved" and "Refused creation may be attempted again in a later run".

## 9. CLI run group

Prerequisite: groups 4, 6 and 7. Evidence: every `run` subcommand behaves as the cli-contract delta specifies, offline and redacted.

- [ ] 9.1 Add the `run` CLI group (`start`, `resume`, `status`, `list`, `rollback`) with `--json`/`--jsonl`, decimal-string amounts, redacted diagnostics, and registration in the root help. Verify with "Run group help", "Root help lists subcommands", "Conflicting output options" and "Run status is read-only".
- [ ] 9.2 Add `run status`/`list` output (run state, counts by work-item state, reserved/used/unused budget, unresolved charges with trace IDs) and `--jsonl` per work item. Verify with "JSON run status" and that no `run status`/`list` invocation reads a credential or opens a connection.
- [ ] 9.3 Extend the offline-startup and network-isolation tests to the `run` group, and assert redaction: a run over synthetic data prints no source text, translation, glossary term or hint in logs or output. Verify with debug logging captured and sentinel labels absent.

## 10. Fixtures, documentation and evidence

Prerequisite: groups 1–9. Evidence: the documented commands run against the packaged JAR; fixtures are synthetic and clean under Gitleaks.

- [ ] 10.1 Add a synthetic permitted plan fixture with remedy links and grades, and verify that no run request or candidate carries a remedy name, abbreviation, grade, native ID or row key (translation-providers "Only label text is translated").
- [ ] 10.2 Write `docs/execution.md` (run model, states, crash matrix, ledger and reconciliation, retry policy, glossary reconciliation) and update README, `docs/architecture.md`, `docs/domain-model.md`, `docs/database-schema.md`, `docs/roadmap.md` and `docs/translation-providers.md` (remove the "belongs to M5" notes). Verify every documented `run` command runs as written against the packaged JAR.
- [ ] 10.3 Record offline evidence: a `mock` run over the synthetic permitted plan to completion, and a second run interrupted at a checkpoint and resumed, with counts, reserved/released amounts and the resume skip counts recorded for the PR.

## 11. Final verification

Prerequisite: all groups. Evidence: full build, strict validation and secret scan pass.

- [ ] 11.1 Run `openspec validate execute-translation-runs --strict`, `./mvnw -B -ntp clean verify` and `gitleaks git --redact .`. Confirm with `git ls-files` that no real data, workspace, settings file with keys or live output is tracked, and record the commands and results.

## Workflow follow-up

- Keep the change active for independent review on a draft pull request that references #4. Request a second-agent review.
- Archive with `openspec-archive-change` and sync the deltas only after review and owner approval; then rerun `openspec validate --all --strict` and `./mvnw -B verify`, and commit on the PR branch.
