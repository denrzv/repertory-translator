# Tasks

## 1. Selection domain

- [x] 1.1 Add `domain.planning` with `PlanSelection`. It covers the working scope, chapter, subtree, row and ID, term, state and memory-decision filters, with union within a filter type, intersection across types and normalized, sorted values for the digest. Verify with unit tests for the "Filters intersect" scenarios.
- [x] 1.2 Add `NativeIdSelector`. It matches native IDs rendered as text, treats integer and text values alike, and reports ambiguous and unknown values with the matching row keys. Verify with unit tests for duplicate IDs, `7` versus `"7"`, and the row key of one duplicate.
- [x] 1.3 Add `TermMatch` (`term-match-v1`, a contiguous word sequence over `TermTokenizer`), with rejection of terms that have no word. Verify with unit tests for the "Case-insensitive word sequence" scenario and edge cases (punctuation, combining marks, supplementary letters).
- [x] 1.4 Add `GlossaryApplicability` (`gloss-apply-v1`): language pair, dataset, case-folded chapter context against the root text, no chapter match for `FLAT` rows, and term match, with entries indexed by first word. Verify with unit tests for the "Chapter-scoped entry" scenario and a flat row.
- [x] 1.5 Add `TranslationUnit` and `UnitId` (`tu-id-v1`) with the `TREE_LABEL` and `FLAT_PATH` strategies over verbatim texts. Verify with a pinned golden unit-ID test and with tests showing that one changed code point or whitespace changes the ID, and that glossary entries and hints do not.
- [x] 1.6 Add `HintSelection` (`tm-hint-v1`): `SUGGESTION` and `HINT` forms in lookup order, at most 3, transmitted only when every supporting evidence entry permits external processing (target-snapshot evidence under the estimation hypothesis), with excluded forms counted. Verify with unit tests for the "Cross-dataset reuse is not external processing" and "Hint from permitted evidence transmitted" scenarios, the cap and the decisions that transmit nothing.
- [x] 1.7 Add `EffectiveInput` (`tp-input-v1`) over the unit ID, the transmitted glossary entries and the hint texts, and the item context hash (`tp-ctx-v1`) including the effective-input ID and eligibility values. Verify with a pinned golden test and with tests for "Same unit, different glossary version" and "Shared effective input estimated once".
- [x] 1.8 Add `DispatchEligibility` (`tp-elig-v1`): local apply, remote translation and remote verification per item, the plan-level `dispatchable` flag and reasons, and per-operation counts. Verify with unit tests for every row of design D5 and the "Unknown rights", "Memory item with non-transmittable evidence" and "Memory-only plan" scenarios.

## 2. Path priority domain

- [x] 2.1 Add `PathGraph` with the parent and child indices, the exact (uncapped) missing count with the single missing node, and fill operations that update credits incrementally on the `2 → 1` and `1 → 0` transitions (design D3). Verify with unit tests for the "Missing set", "Sole-gap credit" and "Exact missing counts" scenarios (three gaps on one path, after one and two fills, an unscheduled gap ancestor), including a flat row and an `UNRESOLVED` row.
- [x] 2.2 Add `PathRanker`:
  - round 0 for `MEMORY` items in source order
  - rounds of `rank-batch-size` with the credit, depth, native ID (integers first) and row key comparator
  - recomputation after each round
  - `source` priority

  Verify with unit tests for every "Round-based ranking", "Memory items placed first" and "Source-order priority" scenario, and the batch-size bounds 1 and 10,000. Add a property test on generated trees (chains of up to 12 gaps, unscheduled gap ancestors, several gaps per path, batch sizes 1 and 100) asserting that after every round the incremental missing counts, single missing nodes and credits equal a full recomputation.
- [x] 2.3 Add `PathProjection`. It counts complete paths at the stages `CURRENT`, `AFTER_MEMORY` and `AFTER_PLAN` with their basis, never filling `UNMATCHED` items, plus the separately labeled `HYPOTHETICAL_UNMATCHED_FILLED` figure for memory-only plans, remedy-linked counts and the cumulative count after each round, in the reporting scope, by counting rows. Verify with unit tests for "Two gaps filled in one round", "Projection equals coverage after filling", "Unmatched items not projected as filled", "Prefix gain equals a recomputation" and "Remedy-linked gain". Add a property test showing that the projection after filling every gap equals coverage of a fully labeled copy of the fixture.

## 3. Estimation domain

- [x] 3.1 Add `Money` (exact `BigDecimal`, rounded up to scale 6, ISO 4217 code) and `CostLine` (known, `ZERO_NO_OPERATIONS` or `BLOCKED_BY_RIGHTS` without currency, or `UNKNOWN` with every missing input as a reason), evaluated in the order of design D6. Add per-currency totals per scenario in code-point order, with the known partial sums and the `COMPLETE` or `PARTIAL` workload coverage with blocked and excluded counts, and the budget results including `BLOCKED_WORK_EXCLUDED`. Verify with unit tests for rounding, unknown propagation, zero and blocked lines adding nothing, "Blocked operations are not zero", "Population emptied by rights", "Partially blocked verification", "Budget with blocked work" and "Two currencies".
- [x] 3.2 Add the `EstimateProfile` records and a strict validation model: the format and version, the optional `note`, `batching`, `assumptions` (`outputCodePointRatio` positive, shares between 0 and 1, `maxRepairAttempts` 0–2), and the roles with dated `CHARACTER` prices and `billedComponents` valid for the role, or `TOKEN` prices with token assumptions. Verify with unit tests for every invalid case in the "Estimate profile file" and "Dated prices" scenarios, including "Billed component not valid for the role".
- [x] 3.3 Add `VolumeModel` (`SOURCE`, `CONTEXT`, `GLOSSARY`, `HINTS`, `OUTPUT`, `CANDIDATE` per item, once per distinct effective input) and `RequestGrouper`: context groups in plan order, request code points of context plus source, glossary and hints, splitting by the item and code point limits, and oversized items. Verify with unit tests for "Code points counted once per effective input", "Glossary and hints counted", "Output ratio missing", "Group split by item limit", "Item larger than the code point limit" and "Siblings share their context".
- [x] 3.4 Add `VerificationPopulation`: subjects per distinct `PROVIDER` effective input and per distinct `MEMORY` unit and reused form, excluding subjects blocked under the estimation hypothesis, and the expected and conservative counts `H`, `B`, `S`, `V`, `R` and `A` with every rounding up. Verify with unit tests for every "Verification population" and "Verification and repair counts" scenario and every row of the design D6 table, including `N` 0, 1, 10, 50, 300, 1,000 and 55,318 and `highRiskShare` 0 and 1.
- [x] 3.5 Add `TokenModel` and `Estimator` (`estimate-v1`), covering:
  - the role inputs and outputs of the "Role inputs and outputs" requirement
  - character costs from `billedComponents` and token costs with request, item and output overheads
  - mean-scaled sampled volumes and their requests
  - expected and conservative scenarios, with `NOT_A_BILLING_BOUND`
  - `ZERO_NO_OPERATIONS` for memory-only plans, empty populations and zero repair attempts
  - the estimation hypothesis for snapshots without external-processing permission, with the not-dispatchable flag in the same estimate section (scenarios "Estimate for a snapshot with unknown rights", "Hypothesis shown in text output" and "No hypothesis for a permitted snapshot")
  - the budget comparison for both scenarios

  Verify with unit tests for every remaining `cost-estimation` scenario, with the arithmetic checked by hand in comments. Keep every method's cognitive complexity at 15 or below.

## 4. Storage

- [x] 4.1 Add migration `V004__translation_planning.sql` with `translation_plan` (including the pinned rights and `report_format`), `translation_unit`, `effective_input` and `plan_item` (including the effective-input ID and eligibility values), as in design D8: CHECK constraints, a unique `plan_digest`, a unique `(plan_id, row_key)`, composite foreign keys to `source_rubric`, `translation_unit` and `effective_input`, and indices for listing and preview. Verify with migration tests on a fresh workspace and on an M2 workspace, and with checksum recording.
- [x] 4.2 Implement `SqlitePlanStore`. It stages the plan, writes items, and units and effective inputs insert-if-absent, in batches of at most 5,000 in their own transactions, and publishes in one transaction. Verify with SQLite tests for staging invisibility, batches over 5,000 items, and no row added on `ALREADY_PLANNED`.
- [x] 4.3 Extend the unified recovery in `WorkspaceMutation`. It deletes `plan_item` rows of `STAGING` plans in batches, then the plan rows, checking the status in each deleting transaction, and never deletes units or effective inputs. Verify with tests for "Plan staging recovered by another command" and with published plans, units and effective inputs staying byte-identical.
- [x] 4.4 Implement `SqlitePlanQueries` for listing, loading a plan's stored report and items in position order, the live `currentVersions` (the latest memory revision and glossary version), and the published items of plans by snapshot and language pair for the glossary preview, all within one read transaction per command. Verify with SQLite tests, including that a staging plan is invisible.

## 5. Planning application service

- [x] 5.1 Add the `ProfileReader` port and `JsonProfileReader` in `adapter.out.filesystem`. It reads read-only with a 1 MiB cap and SHA-256 over the bytes read, then parses strictly (no BOM, no duplicate or unknown fields, exact types). A missing file exits 2; a malformed file exits 3. Verify with adapter tests and an input-unchanged check.
- [x] 5.2 Implement `PlanService.computePlan` as in design D2:
  - input resolution and pinned versions
  - a whole-snapshot load
  - selector resolution before filtering
  - memory matching at the pinned revision through `MemoryMatcher`
  - classification into excluded, preserved and scheduled
  - routes, units, glossary entries, transmitted hints, effective inputs, eligibility and context hashes
  - ranking, projection, estimates and digest

  Keep each method's cognitive complexity at 15 or below. Verify with service tests for every `translation-planning` scenario on the synthetic fixtures, including "Remedy data outside the plan".
- [x] 5.3 Implement `preview` (no lock, no writes) and `create` (`WorkspaceMutation`, digest check under the lock, `ALREADY_PLANNED`, empty plan refused with exit 3, staged write and publish). Verify with tests for "Preview and create agree", "Idempotent creation", "Empty plans not stored" and a byte-unchanged workspace after preview.
- [x] 5.4 Implement `PlanQueryService` (`show` and `list`). It renders the stored report unchanged and appends the live `currentVersions` section, and states `PLANNING_TIME_ELIGIBILITY_ONLY`. Verify with tests for "Newer memory than the plan", "Unknown plan", "Historical plan states its limits", "Preview output equals stored output" and "Plan unchanged by a later rejection" (`--jsonl` output and the `plan` member byte-identical).
- [x] 5.5 Add an ArchUnit rule that `application.memory` and `application.glossary` do not depend on `application.planning`, and that `domain.planning` and `domain.estimate` are framework-free. Verify that the rule fails on a deliberate violation in the existing non-vacuity style.

## 6. Glossary preview

- [x] 6.1 Expose the side-effect-free approval and retirement validation in `GlossaryService`, and implement `GlossaryPreviewService` in `application.planning` as in design D10: one read transaction, the version `L` read and the next version, affected rows per applicable snapshot and label state, and affected stored plans of the entry's language pair evaluated for the change from `L` to `L+1` only, with pinned version, `versionsBehind` and item counts. Verify with service tests for every `glossary` delta scenario, including "Retirement and plans pinned before the entry", "Older plan reported with its pinned version", "Other target language" and "Approval committed after a preview".
- [x] 6.2 Add `--preview`, `--all-scopes`, `--json` and `--jsonl` handling to `glossary approve` and `glossary retire`. They must take no lock, and the workspace must stay byte-unchanged. Verify with CLI tests, including "Preview of a duplicate approval" exiting 2 with the same diagnostic as approval.

## 7. CLI

- [x] 7.1 Add the `PlanCommand` group (`preview`, `create`, `show`, `list`) with the options from the specs, `--budget` parsing, exit-code mapping, and text, `--json` and `--jsonl` renderers with stable field names, amounts as decimal strings, projection stages with their basis, expected and conservative scenarios, eligibility counts and the required notices. The stored report renders with format `tp-report-v1`. Register it in `CommandFactory`. Use constants for repeated literals. Verify with CLI tests for every `cli-contract` delta scenario and the plan report and per-item output scenarios.
- [x] 7.2 Add CLI tests:
  - byte-identical repeated `plan preview --jsonl`
  - preview and `show` leave the workspace byte-unchanged
  - `plan create` refused under a held lock with the workspace unchanged
  - a reading `plan` command on an unmigrated M2 workspace exiting 3 and naming a mutating command
  - root, group and subcommand help creating nothing

  Verify that they all pass.
- [x] 7.3 Add a packaged-JAR integration test for `plan preview --json` and `plan create --json` on the synthetic fixture with the example profile. Verify that it runs under `./mvnw verify`.
- [x] 7.4 Add a separate-process lifecycle test. It kills `plan create` right after its first committed item batch (test-only hook, as in `MemoryLifecycleIT`), then checks that `plan list` shows no plan and that the next mutating command recovers the staging plan. Verify that it passes.

## 8. Fixtures, examples and documentation

- [x] 8.1 Add the synthetic `plan-tree.jsonl` fixture and the rights-restricted memory fixture (design D11) with a README describing each case. Add `src/test/resources/planning/profile-*.json` and `examples/estimate-profile.example.json`, whose provider and model names are placeholders and whose prices are marked fictitious in `note`. Verify that `gitleaks git --redact .` reports no findings and that the example profile parses.
- [x] 8.2 Write `docs/translation-planning.md`:
  - commands, selection semantics, modes and routes
  - ranking with exact missing counts, and the projection stages, with the PRD example
  - units, transmitted hints and effective inputs, and why neither is a cache key
  - the estimate profile format, `estimate-v1` (components, verification and repair arithmetic, scenarios, zero and unknown lines) and its notices
  - per-operation dispatch eligibility, the estimation hypothesis, and the M5 revalidation requirement
  - reproducibility, the digest and the byte-identical output guarantee
  - the glossary preview and its version semantics
  - the M2 planning baseline and its consequences

  Verify that every documented command runs as written against the synthetic fixture.
- [x] 8.3 Update the following, and verify that the links resolve and the rendered tables are correct:
  - `README.md`: planning commands
  - `docs/database-schema.md`: M3 tables as delivered
  - `docs/architecture.md`: CLI examples (`plan preview|create`)
  - `docs/roadmap.md`: the M3 change name `translation-planning`

## 9. Real-snapshot evidence and verification

- [x] 9.1 Extend the opt-in `SynthesisLocalSnapshotIT` with the planning section from design D11. Assert these reconciliations:
  - selected rows = scheduled + preserved + excluded
  - `MEMORY` items = `REUSABLE` count at the same revision
  - scheduled gaps = coverage gaps − quarantined gaps
  - in the memory-only preview, `AFTER_PLAN` = `AFTER_MEMORY` and every provider cost line is `ZERO_NO_OPERATIONS`
  - `ALREADY_PLANNED` on repeated creation
  - unchanged input SHA-256 and content digest

  Report the routes, units, distinct effective inputs, hints excluded by rights, code points by component, requests, first-round figures next to the discovery figures (851 code points, 6,864 paths), the projection stages, the Sleep figures next to discovery (587 gaps, 9,206 code points), durations, peak heap and workspace growth.

  For the first 100, 1,000 and 5,000 `PROVIDER` items in plan order, report the cumulative projected complete paths and the estimated translation volumes (items, effective inputs, code points by component, requests) and translation costs under the example profile, computed in the test with the domain API. Label every amount `FICTITIOUS PROFILE PRICE` and state that no actual provider price was used. Add no CLI option for this.

  Import the real snapshot with its actual recorded rights only, never with artificial `PERMITTED` rights. Print counts, amounts and timings only, never row content. Set no thresholds. Confirm that it is skipped without the property. If the owner runs it, record the output in the PR.
- [x] 9.2 Run `openspec validate translation-planning --strict` and `./mvnw -B verify`, and record the commands and results. Run `gitleaks git --redact .` and confirm that no real data, plans, profiles with real prices or workspaces are tracked (`git status --short`; `git ls-files | grep -E '\.(sqlite|db)$'` lists none).

## 10. Review revision (commit `5726614`)

- [x] 10.1 Round a `TOKEN` cost line once after adding the exact input and output charges (Codex P2). Evidence: `EstimatorTest.tokenLineIsRoundedOnceAfterAddingInputAndOutputCharges` ("Token line rounded once"); `EstimatorTest.handComputedTokenAndCharacterCosts` unchanged.
- [x] 10.2 Show `UNKNOWN` and its reasons on every unknown text total, including totals without any currency (Codex P2). Evidence: `PlanCliTest.textTotalsWithoutAProfileStayVisiblyUnknown` ("No profile").
- [x] 10.3 Report 0 known translation requests when there is no provider work, before requiring batching limits (Codex P2). Evidence: `EstimatorTest.memoryOnlyWithoutProfileHasZeroKnownRequests` ("Memory-only preview", "Memory-only plan without a profile").
- [x] 10.4 Make repair and repair verification `ZERO_NO_OPERATIONS` when `maxRepairAttempts` is 0, before rights are considered, keeping verification `BLOCKED_BY_RIGHTS` for a fully blocked population (MAJOR-01). Evidence: `EstimatorTest.disabledRepairIsZeroEvenWhenVerificationIsBlockedByRights` (fully and partially blocked populations, repair enabled and disabled, memory-only); `EstimatorTest.blockedOperationsAreNotZero` and `noRepairAttempts` unchanged.
- [x] 10.5 Use checked arithmetic for token, request, code-point and attempt counts and reject an unrepresentable estimate with exit 3 (MAJOR-02). Evidence: `EstimatorTest.arithmeticAtTheLongBoundary` ("Largest representable token count" and overflow from each token overhead and a tiny `codePointsPerToken`); `PlanCliTest.overflowingEstimateIsRejectedWithADiagnostic` ("Token overhead overflows the input tokens").
- [x] 10.6 Validate profile and budget currencies as ISO 4217 codes known to `java.util.Currency` (MINOR-01). Evidence: `EstimateProfileTest.currencyMustBeAnActualIso4217Code` ("Currency not in ISO 4217"); `EstimatorTest.budgets` and `PlanCliTest.invalidOptionsExitTwo` with `ABC:100` ("Budget currency not in ISO 4217").
- [x] 10.7 Rerun the verification. Evidence: `./mvnw -B -ntp clean verify` BUILD SUCCESS (624 unit tests, 20 ITs, 1 opt-in skipped); `openspec validate --all --strict` 15/15; `gitleaks git --redact .` no leaks; the opt-in `SynthesisLocalSnapshotIT` passed in 263 s, with every count and fictitious total unchanged from `17a2200`.

## Workflow follow-up

- Keep the change active for independent review on a draft pull request that references #9. Record the CI run and the per-job results.
- Archive with `openspec-archive-change` and sync the deltas into the main specs only after review and owner approval. Then run `openspec validate --all --strict` and `./mvnw -B verify` again, and commit on the PR branch.
