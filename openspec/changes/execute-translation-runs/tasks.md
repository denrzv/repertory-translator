# Tasks

M5 Lite scope revision: Groups 1–4 are implemented and accepted and stay in place. Groups 5–11 are trimmed to the shortest safe path to a useful translation result. Deferred work is listed separately and remains unchecked; it is not part of this change until a follow-up milestone is approved.

## 1. Domain and storage schema — completed

Prerequisite: none. Evidence: `domain.execution`, `domain.accounting` compile; `V005__execution.sql` and `V006__execution_indexes.sql` migrate a fresh workspace and record checksums.

- [x] 1.1 Add `domain.execution` value types (`Run`, `RunState`, `WorkItem`, `WorkItemKind`, `WorkItemState`, `Attempt`, `AttemptState`, `AttemptRef`, immutable digest-verified `ExecutionContext`, `CandidateOrigin`, `CandidateQuality`, `TranslationCandidate`, `ActiveSelection`) with unit tests for equality, immutability, redacted `toString`, digest verification and memory candidates without fabricated external identifiers. Evidence: `ExecutionValuesTest`.
- [x] 1.2 Add `domain.accounting` value types (`BudgetReservationView`, `AccountingEvent`, `UsageEvent`, `UnresolvedCharge`, `MoneyRules`) with exact scale-6 arithmetic, overage and overflow tests. Evidence: `AccountingValuesTest`, `UsageCostTest`, `SqliteMoneyTest`.
- [x] 1.3 Add `V005__execution.sql` with the M5 tables, staging-only/immutability triggers and append-only accounting/usage rules; verify fresh and upgrade migrations, foreign keys and triggers. Evidence: `SqliteWorkspaceTest`, `SqliteRunStoreTest`, `SqliteWorkspaceTest` migration assertions; `V006__execution_indexes.sql` adds only the two Group 4 performance indexes.
- [x] 1.4 Add run/candidate/ledger repository ports and `SqliteRunStore` staging, publication and abandoned-work recovery. Evidence: `SqliteRunStoreTest`, `SqliteRunStore` recovery through other mutating commands.

## 2. Reservation ledger and accounting — completed

Prerequisite: group 1. Evidence: persistent four-balance ledger, idempotent reconciliation and owner settlement tested offline.

- [x] 2.1 Implement persistent SQLite `ReservationLedger` with four balances projected from immutable `accounting_event` rows, atomic consume, restart survival and bounded indexed accounting reads. Evidence: `SqliteReservationLedgerTest`, `ReservationFactoryTest`.
- [x] 2.2 Implement `UsageReconciler` (release `NOT_TRANSMITTED`, settle `USAGE_REPORTED`, hold `UNKNOWN`, overage negative available). Evidence: `UsageReconcilerTest`.
- [x] 2.3 Compute settled cost only from provider usage fields, record one immutable usage event, pin pricing/profile/settings provenance and refuse conflicting replay. Evidence: `UsageCostTest`, `UsageReconcilerTest`.
- [x] 2.4 Implement owner reconciliation with required reason, settle/release decisions, below/above hold handling and conflict refusal. Evidence: `ReconcileServiceTest`.

## 3. Execution context and work items — completed

Prerequisite: group 1. Evidence: context built once, verified and immutable; complete work-item accounting; architecture boundaries.

- [x] 3.1 Implement `ExecutionContextBuilder`/`ExecutionContextVerifier` reusing M4 `RequestBuilder`, persisting canonical redacted settings, contract, context digest and pricing bindings. Evidence: `ExecutionContextBuilderTest`, `JsonProviderSettingsReaderTest`.
- [x] 3.2 Derive disjoint work items in plan order (DISPATCH/APPLY/BLOCKED/OVERSIZED/UNMATCHED) with reconciliation of scheduled item counts. Evidence: `WorkItemDeriverTest`.
- [x] 3.3 Add ArchUnit rules for orchestrator attempt/candidate creation, accounting writers and mock network isolation with non-vacuity tests. Evidence: `ArchitectureTest`, `ArchitectureRulesNonVacuityTest`.

## 4. Orchestrator and atomic checkpointing — completed

Prerequisite: groups 1–3. Evidence: pre-dispatch and post-response transactions never span HTTP; performance corrections keep processing bounded.

- [x] 4.1 Implement `RunOrchestrator.start`: validate plan, build context, stage work items, verify membership and publish run with reservation. Evidence: `RunOrchestratorTest` (unknown/stale/unpermitted plan, rollback, memory-only start).
- [x] 4.2 Implement atomic pre-dispatch and post-response transactions, full attempt/outcome binding, one ledger source of truth and idempotent/conflict-refusing replay for outcomes, candidates and selections. Evidence: `RunOrchestratorTest` fault injection, WireMock and replay tests.
- [x] 4.3 Verify completion semantics (`COMPLETED` with terminal failed items, `UNRESOLVED` with held charge, no retry of ambiguous attempts) and targeted work-item state updates. Evidence: `RunOrchestratorTest`.
- [x] 4.4 Correct Group 4 performance defects: reuse the verified session context in `RunOrchestrator`; make `PlanContextLoader` read only requested plan items and referenced active glossary entries (`ProviderQueries.providerItems(planId, positions)`, `activeGlossaryEntries(version, ids)`); read work items by identity, query pending dispatch directly, use indexed `EXISTS` state checks; bound candidate selection-history queries; add additive `V006__execution_indexes.sql`. Add deterministic bounded-processing regression tests. Evidence: `BoundedExecutionReadsTest` (targeted plan/glossary reads, bounded work-item and selection queries, query plans use `work_item_run_state_kind_position` and `active_translation_run_row`) and `RunOrchestratorTest.executionReusesVerifiedContextAndDoesNotScanWorkItemsPerResponse` (120-item mock run: context loaded once per session, no full work-item scan, individual reads per response). Targeted Maven tests pass (59 unit tests in the selected classes); full `./mvnw -B -ntp clean verify` passes (953 unit tests plus 2 JVM-option tests; 23 integration tests, 2 opt-in skipped) and `openspec validate execute-translation-runs --strict` passes.

## 5. Sequential resume and ownership — retained, simplified

Prerequisite: group 4. Evidence: safe interruption/resume without concurrency or automatic retry.

- [x] 5.1 Implement sequential `ResumeService` processing pending items in plan order one at a time, skipping terminal items, refusing to re-dispatch `IN_FLIGHT`/ambiguous attempts and verifying restored settings/contract/context/pricing with a fresh translation-only `--opt-in` for pending external work. Evidence: `ResumeService` wraps `RunOrchestrator.resume` and `start`; `RunOrchestrator.resume` verifies once, reconciles in-flight attempts through `UsageReconciler.holdInFlight`, and processes pending work sequentially; `RunOrchestratorTest` covers fresh opt-in refusal with completed work skipped and pending work dispatched in order, crash before pre-dispatch commit dispatched once on resume, committed in-flight attempt held `UNRESOLVED` and never resent, retired glossary marked `STALE`, and no automatic retry. Group 8 correction: mock execution needs no external opt-in, and interrupted mock attempts recover terminally as `FAILED|IN_FLIGHT_RECOVERY` without financial hold (`mockResumeNeedsNoOptInAndSkipsCompletedWork`, `interruptedMockAttemptRecoversTerminallyWithoutFinancialHold`).
- [x] 5.2 Enforce single-run ownership: mutating run commands hold the workspace lock for the run duration and refuse a second process. Evidence: `ResumeService.start` and `ResumeService.resume` run under `WorkspaceMutation` with the workspace lock; `MemoryExecutionTest.resumeRefusesWhenWorkspaceLockIsHeldAndSucceedsAfterRelease` verifies refusal while locked, no state change, and success after release.
- [x] 5.3 Complete crash-recovery verification at every point of design D4 using SQLite + WireMock: no duplicate dispatch, no lost terminal work, `IN_FLIGHT` attempts reconciled and never resent. Evidence: `RunOrchestratorTest.resumeDispatchesOnceAfterCrashBeforePreDispatchCommit`, `resumeRequiresFreshOptInSkipsCompletedWorkAndProcessesPendingInOrder` (crash after first post-response commit skips terminal item), and `resumeReconcilesCommittedInFlightAttemptWithoutResending` (attempt `UNRESOLVED`, `HOLD` moves reserve to unresolved, no HTTP request on resume or repeated resume).

## 6. Candidates, provenance and selection — retained, simplified

Prerequisite: group 4. Evidence: immutable candidates with basic provenance; supplied labels preserved; no rollback.

- [x] 6.1 Complete immutable candidate persistence for all Lite origins (`PROVIDER`, `MOCK`, `MEMORY`) with basic provenance and quality rules (provider/mock `MACHINE_TRANSLATED`, memory `IMPORTED_UNVERIFIED` preserving evidence quality, mock distinguishable), extending the minimal Group 4 SQLite provider/mock writes. Evidence: existing `RunOrchestratorTest` provider/mock provenance tests plus `MemoryExecutionTest.memoryOnlyRunAppliesMemoryLocallyWithProvenanceAndStaysOffline` verifying `MEMORY` origin, `IMPORTED_UNVERIFIED` quality, evidence IDs and null external identifiers, and memory evidence quality unchanged.
- [x] 6.2 Complete append-only active selection for successful `MEMORY` and provider results without ever writing `source_rubric.supplied_ru`; verify supplied label preserved (run-execution "Active candidate without overwriting supplied labels"). Evidence: `MemoryExecutionTest.memoryOnlyRunAppliesMemoryLocallyWithProvenanceAndStaysOffline` verifies one active selection per applied `MEMORY` candidate and byte-identical `source_rubric` labels before/after; Group 4 provider/mock selection tests remain green.

## 7. Memory application and Lite safety — retained, simplified

Prerequisite: group 4. Evidence: local memory apply with evidence revalidation; memory-only offline; no automatic retry.

- [x] 7.1 Verify Lite no-retry behavior across outcome classes and resume: non-success terminates `FAILED`, `AMBIGUOUS` stays `UNRESOLVED`/held, no retry attempts or backoff are scheduled, and failed work is not resent on resume. Evidence: `RunOrchestratorTest.ambiguousOutcomeHoldsChargeAndLeavesRunUnresolvedWithoutRetry`, `completedRunMayContainSuccessfulAndFailedItemsWhileUnresolvedBlocksCompletion`, `resumeReconcilesCommittedInFlightAttemptWithoutResending`; no retry path exists in `RunOrchestrator`/`ResumeService`.
- [x] 7.2 Revalidate `MEMORY` evidence before local apply (activity, reuse scope, quality, language/form and policy cap) and isolate stale pending/in-flight work per item without mutating completed candidates. Evidence: `RunOrchestrator.memoryRevalidationFailure` re-reads current published evidence at the latest revision; `MemoryExecutionTest.rejectedOrInvalidatedEvidenceBlocksLocalApplyAndRecordsStaleReason` verifies rejected evidence produces no candidate and records `STALE|MEMORY_EVIDENCE_NOT_ACTIVE`; `RunOrchestratorTest.retiredGlossaryEntryBlocksPendingRequestAsStale` verifies pending stale dispatch is not sent and records stale; completed candidates are never updated; Group 8 correction caches `WorkItemDeriver.derive(content)` in the verified session and reuses it for every `MEMORY` item.
- [x] 7.3 Apply `MEMORY` locally, record `UNMATCHED`, perform no external dispatch/reservation/credential read, and leave external glossaries disabled without altering approved request content. Evidence: `MemoryExecutionTest.memoryOnlyRunAppliesMemoryLocallyWithProvenanceAndStaysOffline` (no reservation, no provider creation for external providers, no credential reads, `UNMATCHED` recorded) and `RunOrchestratorTest.deeplRequestRequiringExternalGlossaryIsRefusedWithoutAlteringContext` (no HTTP, no glossary state, context unchanged, request refused `GLOSSARY_NOT_VERIFIED`).

Groups 5–7 checkpoint evidence: targeted `./mvnw -B -ntp -Dtest=RunOrchestratorTest,MemoryExecutionTest,BoundedExecutionReadsTest test` passes 26 tests; full `./mvnw -B -ntp clean verify` passes 961 unit tests plus 2 JVM-option tests (23 integration tests, 2 opt-in skipped); `openspec validate execute-translation-runs --strict` and `openspec validate --all --strict` pass.

## 8. CLI run group and minimal export — retained, simplified

Prerequisite: groups 4, 6 and 7. Evidence: minimal commands behave as `cli-contract` specifies, offline and redacted.

- [x] 8.1 Add `run` CLI group with only `start`, `resume`, `status`, `reconcile` and `export`, `--json` support, decimal-string amounts, redacted diagnostics, workspace locking and root help registration. DeepL is the sole real MVP provider, mock is offline, and OpenAI is refused as dormant. `start` and `resume` execute under `ResumeService` workspace ownership; paid `start` validates settings/budget/translation-only opt-in before creating a run; mock resume needs no opt-in. Evidence: `RunCommand`, `RunRenderer`, `CliServices`/`CommandFactory` wiring; `RunCliTest` covers run group help/root help, conflicting output options, mock end-to-end start/status/resume/export, paid-start budget/opt-in/glossary/dormant-OpenAI rejection without creating a run, unpermitted plan exit 3, memory-only start without budget/opt-in, and exclusive-workspace behavior via the shared lock; `RunOrchestratorTest` covers mock recovery corrections.
- [x] 8.2 Implement `run status --json` (state, scheduled plan items, candidate count, work-item counts by kind/state, failures, four ledger balances, unresolved charge IDs/amounts), `run reconcile`, and `run export` deterministic atomic JSONL of successful translation results only with no overwrite and no workspace mutation, preserving export rights restrictions (summary count of results whose source snapshot redistribution right is not `PERMITTED` and the local-transfer/no-redistribution notice) and partial coverage. Evidence: read-only `RunQueries`/`SqliteRunQueries`, `RunStatusService`, `RunExportService`, `JsonlRunExportWriter`, and atomic `ReconcileService.reconcile(ExecutionTransaction, ...)` update attempt/work-item/run state without candidates; `RunCliTest` covers status read-only bytes and fields, reconcile missing amount/reason validation, atomic release/attempt/work-item/run completion, idempotent repeat, conflict refusal, export success-only deterministic bytes, no-overwrite/inside-workspace refusal, rights notice/count and partial coverage/failure accounting.
- [x] 8.3 Extend offline-startup/network-isolation tests to the Lite `run` group and assert redacted logs/output contain no source text, translation, glossary term or hint. Evidence: `RunCliTest` asserts run status/start/export JSON and errors omit source/translation text; `CliJarIT.mockRunStatusAndExportAreOfflineAndRedacted` runs the packaged JAR with no credentials, sentinel environment values and blocked proxies through import, plan, run start mock, status, export and resume, asserting empty stderr, no sentinels/source/translation in output, successful JSONL file and no network access.

Group 8 checkpoint evidence: targeted `./mvnw -B -ntp -Dtest=RunCliTest,RunOrchestratorTest,MemoryExecutionTest test` passes; full `./mvnw -B -ntp clean verify` passes 969 unit tests plus 2 JVM-option tests (24 integration tests, 2 opt-in skipped); `openspec validate execute-translation-runs --strict` and `openspec validate --all --strict` pass.

## 9. Fixtures, documentation and evidence — retained, simplified

Prerequisite: groups 1–8. Evidence: documented Lite commands run against the packaged JAR; synthetic fixtures clean under Gitleaks.

- [ ] 9.1 Add a synthetic permitted plan fixture with remedy links, grades and native IDs; verify no external payload carries remedy data or native source identifiers while local `MEMORY` candidates keep source-row provenance (translation-providers "Only label text is translated", run-execution "Candidate persistence and provenance").
- [ ] 9.2 Write `docs/execution.md` for M5 Lite (sequential run model, states, two transactions, crash matrix, ledger/reconcile, memory apply, minimal commands/export, explicit deferrals) and update README/architecture/domain-model/database-schema/roadmap/translation-providers for the revised Lite scope. Verify documented commands against the packaged JAR.
- [ ] 9.3 Record offline evidence: mock run over synthetic permitted plan to completion, interrupted run resumed, memory-only run, and minimal JSONL export of successful results, with counts/balances and resume skip counts for the PR.

## 10. Final verification — retained

Prerequisite: completed Lite tasks only (Groups 5–9 retained). Evidence: full build, strict validation and secret scan pass.

- [ ] 10.1 Run `openspec validate execute-translation-runs --strict`, `./mvnw -B -ntp clean verify` and `gitleaks git --redact .`. Confirm with `git ls-files` that no real data, workspace, settings file with keys or live output is tracked, and record commands/results.

## Deferred backlog — not M5 Lite (non-checkbox; follow-up milestones)

These items are deferred until the owner approves separate follow-up milestones. They are outside active completion tracking and must not be implemented in this change.

- D-1 Concurrent scheduling: `WorkScheduler`, bounded in-flight semaphore, `--concurrency` option and slow-stub concurrency tests (old task 5.1 concurrency portion).
- D-2 Automatic retry/backoff machinery: retry decision matrix, retryable outcomes, persisted retry scheduling, exponential backoff/jitter and retry-limit tests (old task 7.1 and design D9).
- D-3 Advanced rollback and selection management: `run rollback`, prior-selection restoration, newer-run selection guards and targeted correction workflows (old task 6.3).
- D-4 External DeepL glossary lifecycle and persistent reconciliation: `GLOSSARY_LOOKUP`/`GLOSSARY_ENTRIES`/`GLOSSARY_CREATE` execution, `glossary_resolution` persistence, per-glossary-operation attempts, remote glossary opt-ins and reconciliation tests (old group 8 tasks 8.1–8.2 and deepl-provider delta).
- D-5 Nonessential reporting features: `run list`, `run status --jsonl`, extended status/summary reports beyond minimal JSON status and successful-result export (old group 9 reporting portions).

## Workflow follow-up

- Keep the change active for independent review on a draft pull request that references #4. Request a second-agent review.
- Archive with `openspec-archive-change` and sync deltas only after review and owner approval; then rerun `openspec validate --all --strict` and `./mvnw -B verify`, and commit on the PR branch.
