# Tasks

M5 Lite tracks 30 tasks for [#4](https://github.com/denrzv/repertory-translator/issues/4). See the [proposal](proposal.md) for scope and deferrals.

## 1. Domain and storage schema

Prerequisite: none. Evidence: `domain.execution`, `domain.accounting` compile; `V005__execution.sql` and `V006__execution_indexes.sql` migrate a fresh workspace and record checksums.

- [x] 1.1 Add `domain.execution` value types (`Run`, `RunState`, `WorkItem`, `WorkItemKind`, `WorkItemState`, `Attempt`, `AttemptState`, `AttemptRef`, immutable digest-verified `ExecutionContext`, `CandidateOrigin`, `CandidateQuality`, `TranslationCandidate`, `ActiveSelection`) with unit tests for equality, immutability, redacted `toString`, digest verification and memory candidates without fabricated external identifiers. Evidence: `ExecutionValuesTest`.
- [x] 1.2 Add `domain.accounting` value types (`BudgetReservationView`, `AccountingEvent`, `UsageEvent`, `UnresolvedCharge`, `MoneyRules`) with exact scale-6 arithmetic, overage and overflow tests. Evidence: `AccountingValuesTest`, `UsageCostTest`, `SqliteMoneyTest`.
- [x] 1.3 Add `V005__execution.sql` with the M5 tables, staging-only/immutability triggers and append-only accounting/usage rules; verify fresh and upgrade migrations, foreign keys and triggers. Evidence: `SqliteWorkspaceTest` and `SqliteRunStoreTest`; `V006__execution_indexes.sql` adds only the two Group 4 performance indexes.
- [x] 1.4 Add run/candidate/ledger repository ports and `SqliteRunStore` staging, publication and abandoned-work recovery. Evidence: `SqliteRunStoreTest`, `SqliteRunStore` recovery through other mutating commands.

## 2. Reservation ledger and accounting

Prerequisite: group 1. Evidence: persistent four-balance ledger, idempotent reconciliation and owner settlement tested offline.

- [x] 2.1 Implement persistent SQLite `ReservationLedger` with four balances projected from immutable `accounting_event` rows, atomic consume, restart survival and bounded indexed accounting reads. Evidence: `SqliteReservationLedgerTest`, `ReservationFactoryTest`.
- [x] 2.2 Implement `UsageReconciler` (release `NOT_TRANSMITTED`, settle `USAGE_REPORTED`, hold `UNKNOWN`, overage negative available). Evidence: `UsageReconcilerTest`.
- [x] 2.3 Compute settled cost only from provider usage fields, record one immutable usage event, pin pricing/profile/settings provenance and refuse conflicting replay. Evidence: `UsageCostTest`, `UsageReconcilerTest`.
- [x] 2.4 Implement owner reconciliation with required reason, settle/release decisions, below/above hold handling and conflict refusal. Evidence: `ReconcileServiceTest`.

## 3. Execution context and work items

Prerequisite: group 1. Evidence: context built once, verified and immutable; complete work-item accounting; architecture boundaries.

- [x] 3.1 Implement `ExecutionContextBuilder`/`ExecutionContextVerifier` reusing M4 `RequestBuilder`, persisting canonical redacted settings, contract, context digest and pricing bindings. Evidence: `ExecutionContextBuilderTest`, `JsonProviderSettingsReaderTest`.
- [x] 3.2 Derive disjoint work items in plan order (DISPATCH/APPLY/BLOCKED/OVERSIZED/UNMATCHED) with reconciliation of scheduled item counts. Evidence: `WorkItemDeriverTest`.
- [x] 3.3 Add ArchUnit rules for orchestrator attempt/candidate creation, accounting writers and mock network isolation with non-vacuity tests. Evidence: `ArchitectureTest`, `ArchitectureRulesNonVacuityTest`.

## 4. Orchestrator and atomic checkpointing

Prerequisite: groups 1–3. Evidence: pre-dispatch and post-response transactions never span HTTP; performance corrections keep processing bounded.

- [x] 4.1 Implement `RunOrchestrator.start`: validate plan, build context, stage work items, verify membership and publish run with reservation. Evidence: `RunOrchestratorTest` (unknown/stale/unpermitted plan, rollback, memory-only start).
- [x] 4.2 Implement atomic pre-dispatch and post-response transactions, full attempt/outcome binding, one ledger source of truth and idempotent/conflict-refusing replay for outcomes, candidates and selections. Evidence: `RunOrchestratorTest` fault injection, WireMock and replay tests.
- [x] 4.3 Verify completion semantics (`COMPLETED` with terminal failed items, `UNRESOLVED` with held charge, no retry of ambiguous attempts) and targeted work-item state updates. Evidence: `RunOrchestratorTest`.
- [x] 4.4 Correct Group 4 performance defects: reuse the verified session context in `RunOrchestrator`; make `PlanContextLoader` read only requested plan items and referenced active glossary entries (`ProviderQueries.providerItems(planId, positions)`, `activeGlossaryEntries(version, ids)`); read work items by identity, query pending dispatch directly, use indexed `EXISTS` state checks; bound candidate selection-history queries; add additive `V006__execution_indexes.sql`. Add deterministic bounded-processing regression tests. Evidence: `BoundedExecutionReadsTest` (targeted reads and both V006 indexes) and `RunOrchestratorTest.executionReusesVerifiedContextAndDoesNotScanWorkItemsPerResponse` (120 items, one context load, no per-response scan).

## 5. Sequential resume and ownership

Prerequisite: group 4. Evidence: safe interruption/resume without concurrency or automatic retry.

- [x] 5.1 Implement sequential `ResumeService` processing pending items in plan order one at a time, skipping terminal items, refusing to re-dispatch `IN_FLIGHT`/ambiguous attempts and verifying restored settings/contract/context/pricing with a fresh translation-only `--opt-in` for pending external work. Evidence: `RunOrchestratorTest` covers fresh external consent, skipped terminal items, mock recovery without opt-in or hold, and no resend of in-flight work.
- [x] 5.2 Enforce single-run ownership: mutating run commands hold the workspace lock for the run duration and refuse a second process. Evidence: `MemoryExecutionTest.resumeRefusesWhenWorkspaceLockIsHeldAndSucceedsAfterRelease`.
- [x] 5.3 Complete crash-recovery verification at every point of design D4 using SQLite + WireMock: no duplicate dispatch, no lost terminal work, `IN_FLIGHT` attempts reconciled and never resent. Evidence: `RunOrchestratorTest` fault injection before and after the pre-dispatch commit and after the response commit. Repeated resume never resends a committed attempt.

## 6. Candidates, provenance and selection

Prerequisite: group 4. Evidence: immutable candidates with basic provenance; supplied labels preserved; no rollback.

- [x] 6.1 Complete immutable candidate persistence for all Lite origins (`PROVIDER`, `MOCK`, `MEMORY`) with basic provenance and quality rules (provider/mock `MACHINE_TRANSLATED`, memory `IMPORTED_UNVERIFIED` preserving evidence quality, mock distinguishable), extending the minimal Group 4 SQLite provider/mock writes. Evidence: `RunOrchestratorTest` and `MemoryExecutionTest.memoryOnlyRunAppliesMemoryLocallyWithProvenanceAndStaysOffline`.
- [x] 6.2 Complete append-only active selection for successful `MEMORY` and provider results without ever writing `source_rubric.supplied_ru`; verify supplied label preserved (run-execution "Active candidate without overwriting supplied labels"). Evidence: `MemoryExecutionTest` checks active selection, unchanged supplied labels and evidence quality. `RunOrchestratorTest` checks provider and mock selections.

## 7. Memory application and Lite safety

Prerequisite: group 4. Evidence: local memory apply with evidence revalidation; memory-only offline; no automatic retry.

- [x] 7.1 Verify Lite no-retry behavior across outcome classes and resume: non-success terminates `FAILED`, `AMBIGUOUS` stays `UNRESOLVED`/held, no retry attempts or backoff are scheduled, and failed work is not resent on resume. Evidence: `RunOrchestratorTest` checks ambiguous, failed and interrupted attempts without retry.
- [x] 7.2 Revalidate `MEMORY` evidence before local apply (activity, reuse scope, quality, language/form and policy cap) and isolate stale pending/in-flight work per item without mutating completed candidates. Evidence: `MemoryExecutionTest.rejectedOrInvalidatedEvidenceBlocksLocalApplyAndRecordsStaleReason` and `RunOrchestratorTest.retiredGlossaryEntryBlocksPendingRequestAsStale`.
- [x] 7.3 Apply `MEMORY` locally, record `UNMATCHED`, perform no external dispatch/reservation/credential read, and leave external glossaries disabled without altering approved request content. Evidence: `MemoryExecutionTest` and `RunOrchestratorTest.deeplRequestRequiringExternalGlossaryIsRefusedWithoutAlteringContext`.

## 8. CLI run group and minimal export

Prerequisite: groups 4, 6 and 7. Evidence: minimal commands behave as `cli-contract` specifies, offline and redacted.

- [x] 8.1 Add `run` CLI group with only `start`, `resume`, `status`, `reconcile` and `export`, `--json` support, decimal-string amounts, redacted diagnostics, workspace locking and root help registration. DeepL is the sole real MVP provider, mock is offline, and OpenAI is refused as dormant. `start` and `resume` execute under `ResumeService` workspace ownership; paid `start` validates settings/budget/translation-only opt-in before creating a run; mock resume needs no opt-in. Evidence: `RunCliTest` covers help, option and permission failures, mock and memory-only execution. `RunOrchestratorTest` verifies that a missing credential leaves work pending until explicit resume. `CliJarIT` checks the published ID on start stderr.
- [x] 8.2 Implement `run status --json` (state, scheduled plan items, candidate count, work-item counts by kind/state, failures, four ledger balances, unresolved charge IDs/amounts), `run reconcile`, and `run export` deterministic atomic JSONL of successful translation results only with no overwrite and no workspace mutation, preserving export rights restrictions (summary count of results whose source snapshot redistribution right is not `PERMITTED` and the local-transfer/no-redistribution notice) and partial coverage. Evidence: `RunCliTest` checks status, decisions, partial coverage, rights and atomic export. `RunOrchestratorTest` covers holds on success, terminal failure and ambiguity, zero amounts, replay and conflicting decisions.
- [x] 8.3 Extend offline-startup/network-isolation tests to the Lite `run` group and assert redacted logs/output contain no source text, translation, glossary term or hint. Evidence: `RunCliTest` and `CliJarIT.mockRunStatusAndExportAreOfflineAndRedacted` verify redaction, including the start diagnostic, with synthetic inputs.

## 9. Fixtures, documentation and evidence

Prerequisite: groups 1–8. Evidence: documented Lite commands run against the packaged JAR; synthetic fixtures clean under Gitleaks.

- [x] 9.1 Add a synthetic permitted plan fixture with remedy links, grades and native IDs; verify no external payload carries remedy data or native source identifiers while local `MEMORY` candidates keep source-row provenance (translation-providers "Only label text is translated", run-execution "Candidate persistence and provenance"). Evidence: `RemedyDataNotTransmittedTest` checks the permitted `SynthesisFixture` and prepared payloads. `MemoryExecutionTest` joins candidates to the snapshot, source row and planned reuse.
- [x] 9.2 Write `docs/execution.md` for M5 Lite (sequential run model, states, two transactions, crash matrix, ledger/reconcile, memory apply, minimal commands/export, explicit deferrals) and update README/architecture/domain-model/database-schema/roadmap/translation-providers for the revised Lite scope. Verify documented commands against the packaged JAR. Evidence: `docs/execution.md` ran against the packaged JAR in a fresh workspace. All six commands exited 0, with the run ID on start stderr and three mock JSONL rows.
- [x] 9.3 Record offline evidence: mock run over synthetic permitted plan to completion, interrupted run resumed, memory-only run, and minimal JSONL export of successful results, with counts/balances and resume skip counts for the PR. Evidence: Packaged JAR, synthetic only. Mock 3/3. Killed after 2 of 20 batches, resumed 18, then 0, 1,000 distinct rows with byte-identical repeated exports. Memory-only 3 applied, 5 unmatched, 0 dispatches. No reservation or holds on either path.

## 10. Final verification

Prerequisite: completed Lite tasks only (groups 1–9). Evidence: full build, strict validation and secret scan pass.

- [x] 10.1 Run `openspec validate execute-translation-runs --strict`, `./mvnw -B -ntp clean verify` and `gitleaks git --redact .`. Confirm with `git ls-files` that no real data, workspace, settings file with keys or live output is tracked, and record commands/results. Evidence: `./mvnw -B -ntp clean verify` passed (976 unit/JVM, 22 integration, 2 opt-in skipped). Both strict OpenSpec validations, `gitleaks git --redact .` and tracked-file inspection passed. No private data, workspace, credentials or live output tracked.

## Delivery

Keep this change active on the draft PR for #4 through independent Claude review. Archive and sync only with owner approval, then repeat strict validation and Maven verification on the PR branch. Merge remains an owner decision.
