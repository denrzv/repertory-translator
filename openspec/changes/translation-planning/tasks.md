# Tasks

## 1. Selection domain

- [ ] 1.1 Add `domain.planning` with `PlanSelection`. It covers the working scope, chapter, subtree, row and ID, term, state and memory-decision filters, with union within a filter type, intersection across types and normalized, sorted values for the digest. Verify with unit tests for the "Filters intersect" scenarios.
- [ ] 1.2 Add `NativeIdSelector`. It matches native IDs rendered as text, treats integer and text values alike, and reports ambiguous and unknown values with the matching row keys. Verify with unit tests for duplicate IDs, `7` versus `"7"`, and the row key of one duplicate.
- [ ] 1.3 Add `TermMatch` (`term-match-v1`, a contiguous word sequence over `TermTokenizer`), with rejection of terms that have no word. Verify with unit tests for the "Case-insensitive word sequence" scenario and edge cases (punctuation, combining marks, supplementary letters).
- [ ] 1.4 Add `GlossaryApplicability` (`gloss-apply-v1`): language pair, dataset, case-folded chapter context against the root text, no chapter match for `FLAT` rows, and term match, with entries indexed by first word. Verify with unit tests for the "Chapter-scoped entry" scenario and a flat row.
- [ ] 1.5 Add `TranslationUnit` and `UnitId` (`tu-id-v1`) with the `TREE_LABEL` and `FLAT_PATH` strategies over verbatim texts, and the item context hash (`tp-ctx-v1`). Verify with a pinned golden unit-ID test and with tests showing that one changed code point or whitespace changes the ID.

## 2. Path priority domain

- [ ] 2.1 Add `PathGraph` with the parent and child indices, the missing count capped at 2 with the single missing node, and fill operations that update credits incrementally. Verify with unit tests for the "Missing set" and "Sole-gap credit" scenarios, including a flat row and an `UNRESOLVED` row.
- [ ] 2.2 Add `PathRanker`:
  - round 0 for `MEMORY` items in source order
  - rounds of `rank-batch-size` with the credit, depth, native ID (integers first) and row key comparator
  - recomputation after each round
  - `source` priority

  Verify with unit tests for every "Round-based ranking", "Memory items placed first" and "Source-order priority" scenario, and the batch-size bounds 1 and 10,000.
- [ ] 2.3 Add `PathProjection`. It counts complete paths now, after memory and after the plan, plus remedy-linked counts, in the reporting scope, by counting rows. Verify with unit tests for "Two gaps filled in one round", "Projection equals coverage after filling" and "Remedy-linked gain". Add a property test showing that the projection after filling every gap equals coverage of a fully labeled copy of the fixture.

## 3. Estimation domain

- [ ] 3.1 Add `Money` (exact `BigDecimal`, rounded up to scale 6, ISO 4217 code) and `CostLine` (known, or `UNKNOWN` with a reason). Add per-currency totals in code-point order, with the known partial sums. Verify with unit tests for rounding, unknown propagation and "Two currencies".
- [ ] 3.2 Add the `EstimateProfile` records and a strict validation model: the format and version, the optional `note`, `batching`, `assumptions` (`maxRepairAttempts` ≤ 2, shares between 0 and 1), and the roles with dated `CHARACTER` or `TOKEN` prices. Verify with unit tests for every invalid case in the "Estimate profile file" and "Dated prices" scenarios.
- [ ] 3.3 Add `RequestGrouper`: context groups in plan order, splitting by the item and code point limits, and oversized units. Verify with unit tests for "Group split by item limit", "Unit larger than the code point limit" and "Siblings share their context".
- [ ] 3.4 Add `TokenModel`, `VerificationBound` and `Estimator` (`estimate-v1`), covering:
  - character and token costs, and `contextBilled`
  - the sample size (2 %, minimum 20, maximum 200, capped by the population)
  - high-risk and repair shares
  - expected and upper-bound costs
  - memory-only zeros
  - the budget comparison

  Verify with unit tests for every `cost-estimation` scenario, with the arithmetic checked by hand in comments.

## 4. Storage

- [ ] 4.1 Add migration `V004__translation_planning.sql` with `translation_plan`, `translation_unit` and `plan_item`, as in design D7: CHECK constraints, a unique `plan_digest`, a unique `(plan_id, row_key)`, composite foreign keys to `source_rubric` and `translation_unit`, and indices for listing and preview. Verify with migration tests on a fresh workspace and on an M2 workspace, and with checksum recording.
- [ ] 4.2 Implement `SqlitePlanStore`. It stages the plan, writes items and units insert-if-absent in batches of at most 5,000 in their own transactions, and publishes in one transaction. Verify with SQLite tests for staging invisibility, batches over 5,000 items, and no row added on `ALREADY_PLANNED`.
- [ ] 4.3 Extend the unified recovery in `WorkspaceMutation`. It deletes `plan_item` rows of `STAGING` plans in batches, then the plan rows, checking the status in each deleting transaction, and never deletes units. Verify with tests for "Plan staging recovered by another command" and with published plans and units staying byte-identical.
- [ ] 4.4 Implement `SqlitePlanQueries` for listing, loading a plan's stored report and items in position order, live currency (the latest memory revision and glossary version), and the published items of plans by snapshot for the glossary preview. Verify with SQLite tests, including that a staging plan is invisible.

## 5. Planning application service

- [ ] 5.1 Add the `ProfileReader` port and `JsonProfileReader` in `adapter.out.filesystem`. It reads read-only with a 1 MiB cap and SHA-256 over the bytes read, then parses strictly (no BOM, no duplicate or unknown fields, exact types). A missing file exits 2; a malformed file exits 3. Verify with adapter tests and an input-unchanged check.
- [ ] 5.2 Implement `PlanService.computePlan` as in design D2:
  - input resolution and pinned versions
  - a whole-snapshot load
  - selector resolution before filtering
  - memory matching at the pinned revision through `MemoryMatcher`
  - classification into excluded, preserved and scheduled
  - routes, units, glossary entries and context hashes
  - ranking, projection, estimates and digest

  Keep each method's cognitive complexity at 15 or below. Verify with service tests for every `translation-planning` scenario on the synthetic fixtures.
- [ ] 5.3 Implement `preview` (no lock, no writes) and `create` (`WorkspaceMutation`, digest check under the lock, `ALREADY_PLANNED`, empty plan refused with exit 3, staged write and publish). Verify with tests for "Preview and create agree", "Idempotent creation", "Empty plans not stored" and a byte-unchanged workspace after preview.
- [ ] 5.4 Implement `PlanQueryService` (`show` and `list`) and dispatch eligibility from the snapshot's external-processing right. Verify with tests for "Newer memory than the plan", "Unknown plan", "Unknown rights" and "Plan unchanged by a later rejection" (show output byte-identical).
- [ ] 5.5 Add an ArchUnit rule that `application.memory` and `application.glossary` do not depend on `application.planning`, and that `domain.planning` and `domain.estimate` are framework-free. Verify that the rule fails on a deliberate violation in the existing non-vacuity style.

## 6. Glossary preview

- [ ] 6.1 Expose the side-effect-free approval and retirement validation in `GlossaryService`, and implement `GlossaryPreviewService` in `application.planning`: the next version number, affected rows per applicable snapshot and label state, and affected stored plans with their item counts. Verify with service tests for every `glossary` delta scenario.
- [ ] 6.2 Add `--preview`, `--all-scopes`, `--json` and `--jsonl` handling to `glossary approve` and `glossary retire`. They must take no lock, and the workspace must stay byte-unchanged. Verify with CLI tests, including "Preview of a duplicate approval" exiting 2 with the same diagnostic as approval.

## 7. CLI

- [ ] 7.1 Add the `PlanCommand` group (`preview`, `create`, `show`, `list`) with the options from the specs, `--budget` parsing, exit-code mapping, and text, `--json` and `--jsonl` renderers with stable field names, amounts as decimal strings and the required notices. Register it in `CommandFactory`. Use constants for repeated literals. Verify with CLI tests for every `cli-contract` delta scenario and the plan report and per-item output scenarios.
- [ ] 7.2 Add CLI tests:
  - byte-identical repeated `plan preview --jsonl`
  - preview and `show` leave the workspace byte-unchanged
  - `plan create` refused under a held lock with the workspace unchanged
  - a reading `plan` command on an unmigrated M2 workspace exiting 3 and naming a mutating command
  - root, group and subcommand help creating nothing

  Verify that they all pass.
- [ ] 7.3 Add a packaged-JAR integration test for `plan preview --json` and `plan create --json` on the synthetic fixture with the example profile. Verify that it runs under `./mvnw verify`.
- [ ] 7.4 Add a separate-process lifecycle test. It kills `plan create` right after its first committed item batch (test-only hook, as in `MemoryLifecycleIT`), then checks that `plan list` shows no plan and that the next mutating command recovers the staging plan. Verify that it passes.

## 8. Fixtures, examples and documentation

- [ ] 8.1 Add the synthetic `plan-tree.jsonl` fixture (design D10) with a README describing each case. Add `src/test/resources/planning/profile-*.json` and `examples/estimate-profile.example.json`, whose provider and model names are placeholders and whose prices are marked fictitious in `note`. Verify that `gitleaks git --redact .` reports no findings and that the example profile parses.
- [ ] 8.2 Write `docs/translation-planning.md`:
  - commands, selection semantics, modes and routes
  - ranking and projection, with the PRD example
  - the estimate profile format, `estimate-v1` and its notices
  - dispatch eligibility, reproducibility and the digest
  - the glossary preview
  - the M2 planning baseline and its consequences

  Verify that every documented command runs as written against the synthetic fixture.
- [ ] 8.3 Update the following, and verify that the links resolve and the rendered tables are correct:
  - `README.md`: planning commands
  - `docs/database-schema.md`: M3 tables as delivered
  - `docs/architecture.md`: CLI examples (`plan preview|create`)
  - `docs/roadmap.md`: the M3 change name `translation-planning`

## 9. Real-snapshot evidence and verification

- [ ] 9.1 Extend the opt-in `SynthesisLocalSnapshotIT` with the planning section from design D10. Assert these reconciliations:
  - selected rows = scheduled + preserved + excluded
  - `MEMORY` items = `REUSABLE` count at the same revision
  - scheduled gaps = coverage gaps − quarantined gaps
  - `ALREADY_PLANNED` on repeated creation
  - unchanged input SHA-256 and content digest

  Report the routes, units, code points, context code points, requests, first-round figures next to the discovery figures (851 code points, 6,864 paths), projected paths, the Sleep figures next to discovery (587 gaps, 9,206 code points), durations, peak heap and workspace growth. Print counts and timings only, never row content. Set no thresholds. Confirm that it is skipped without the property. If the owner runs it, record the output in the PR.
- [ ] 9.2 Run `openspec validate translation-planning --strict` and `./mvnw -B verify`, and record the commands and results. Run `gitleaks git --redact .` and confirm that no real data, plans, profiles with real prices or workspaces are tracked (`git status --short`; `git ls-files | grep -E '\.(sqlite|db)$'` lists none).

## Workflow follow-up

- Keep the change active for independent review on a draft pull request that references #9. Record the CI run and the per-job results.
- Archive with `openspec-archive-change` and sync the deltas into the main specs only after review and owner approval. Then run `openspec validate --all --strict` and `./mvnw -B verify` again, and commit on the PR branch.
