# Design

## Context

### What M1 and M2 provide

M1 and M2 already provide everything planning reads:
- published snapshots with `rubric_path` (path kind, `ancestors_json`, depth, eligibility) and supplied labels
- coverage rules for gaps and complete paths
- memory lookup at a pinned published revision, with byte-identical historical output (`MemoryMatcher`, `LookupService`, `SnapshotRowSource`)
- the append-only versioned glossary with the `TermTokenizer` and case-folded term and context keys
- `WorkspaceMutation`, the shared lock, migration, recovery and publish lifecycle

See proposal.md for the motivation and scope. The specs in this change define the behavior.

### Planning baseline

These figures come from the opt-in M2 run (`SynthesisLocalSnapshotIT` on the licensed local file, PR #15) and from `docs/discovery/synthesis.md`.

| Measure | Value |
|---|---|
| Main scope rows / supplied / gaps | 179,041 / 123,723 / 55,318 |
| Gap source code points | 733,583 |
| Complete paths (main) | 97,989 |
| Lookup over all gaps | `REUSABLE` 269 · `SUGGESTION` 749 · `CONFLICT` 914 · `HINT` 23,606 · `NO_MATCH` 29,780 · `QUARANTINED` 0 |
| Lookup tiers | `TEXT` 23,606 · `PARENT` 1,075 · `CHAPTER_PARENT` 857 · none 29,780 |
| Top 100 sole gaps (discovery) | 851 code points, 6,864 paths |
| Sleep | 2,928 rows, 587 gaps, 9,206 gap code points, 2,218 complete paths |
| Rights | all three `UNKNOWN` |
| Durations / size | import + coverage 43 s; build 80–92 s; lookup 6.5–7.7 s at about 470 MiB peak heap; workspace 872 MiB |

### Consequences for the design

- **Routes.** About 99.5 % of the gaps will take route `PROVIDER`. A memory-only plan fills 269 rows, so it is mainly a correctness and safety preview. It is not a cost lever.
- **Ranking.** Ranking matters more than memory. The first 100 sole gaps already complete about 7 % of the remaining incomplete paths for about 0.1 % of the gap code points.
- **Planning speed.** One lookup pass over 55k gaps takes seconds, so a plan may run the full lookup synchronously.
- **Plan size.** A stored plan adds at most about 55k item rows. That is small next to 872 MiB, but a plan must not copy every hint's full evidence list (`HINT` rows at the `TEXT` tier can have hundreds of supporting entries).
- **Rights.** Every real plan is not dispatchable until the owner grants external processing. That flag must be visible.

## Goals / Non-Goals

**Goals:**
- One deterministic planning function serves preview and create. Create only persists its result.
- A plan carries enough pinned inputs to be reproduced and audited without the original profile file or the latest memory state.
- Every count reconciles: selected = scheduled + preserved + excluded, and the scheduled routes add up to the items.

**Non-Goals:**
- Executing, batching for real dispatch or reserving budget (M5). Requests are an estimate grouping only.
- Detecting high-risk items (M6). Verification volume comes from explicit shares.
- Incremental re-planning or plan diffs. A new plan is created instead.

## Decisions

### D1 — Packages and ports

- **`domain.planning`** (pure, no I/O):
  - `PlanSelection` (normalized filters, union per type, intersection across types)
  - `NativeIdSelector`
  - `TermMatch` (`term-match-v1`, built on `TermTokenizer`)
  - `GlossaryApplicability` (`gloss-apply-v1`)
  - `TranslationUnit` and `UnitId` (`tu-id-v1`)
  - `Route`, `PlanItem`
  - `PathGraph` (parents, gap flags, missing counts)
  - `PathRanker` (credit and rounds)
  - `PathProjection`
  - `PlanDigest` (`tp-id-v1`)
- **`domain.estimate`**:
  - `EstimateProfile` and its parsed records
  - `Money` (`BigDecimal` and currency, rounding up to scale 6)
  - `RequestGrouper`, `TokenModel`, `VerificationBound`
  - `Estimator` (`estimate-v1`)
  - `CostLine` (a known amount, or `UNKNOWN` with a reason)
- **`application.planning`**:
  - `PlanService` (`preview` and `create` share `computePlan`)
  - `PlanQueryService` (`show` and `list`)
  - `GlossaryPreviewService` (D9)
  - ports `PlanStore` (writes under the lock), `PlanQueries` (reads) and `ProfileReader`
  - reuses `application.memory.SnapshotRowSource` and `MemoryMatcher`, and the `application.glossary` queries and approval validation
- **`adapter.out.sqlite`**: `SqlitePlanStore`, `SqlitePlanQueries`, migration V004.
- **`adapter.out.filesystem`**: `JsonProfileReader`. It reads the profile once into memory (at most 1 MiB), hashes the bytes it read, and parses those bytes strictly with Jackson. The file is opened read-only.
- **`adapter.in.cli`**: the `PlanCommand` group (`preview`, `create`, `show`, `list`) and a `--preview` option on `glossary approve` and `glossary retire`.

Dependency direction: `application.planning → application.memory` and `application.planning → application.glossary`, never the reverse. The glossary preview needs both glossary validation and stored plans, so it lives in `application.planning` (`GlossaryPreviewService`), and the existing `glossary approve|retire` CLI commands call it when `--preview` is given. `GlossaryService` exposes its approval and retirement validation as a side-effect-free method, so preview and the real change refuse identically. A new ArchUnit rule asserts that `application.memory` and `application.glossary` do not depend on `application.planning`.

**Alternative:** put planning inside `application.memory`. Rejected, because planning owns its own lifecycle, tables and estimates.

### D2 — Computing a plan

`computePlan` is a pure pipeline over streamed rows. It runs the same way for preview and create.

1. **Resolve the inputs.**
   - snapshot, as in coverage
   - memory revision, through the existing revision validation
   - glossary version
   - profile, through `ProfileReader`
   - budget

   An error here exits with code 2 or 3 before any row is read.
2. **Load the snapshot.** One pass over `SnapshotRowSource` loads every row of the snapshot (about 250k on the real file) into compact arrays:
   - row key, native ID, chapter ID, scope, path kind, eligibility and reasons
   - the parent index, depth and supplied-label flag
   - the remedy-link flag, from one grouped query over `source_remedy_link`

   Credit and projection need every row, not only the selected ones. The text of each row is kept for selected rows only.
3. **Resolve the selectors.** Selectors are resolved against the whole snapshot first, so the "unknown", "ambiguous" and "outside the working scope" errors (exit 2) do not depend on the other filters. `--subtree` expands through a child index built from the parent indices.
4. **Apply the filters.**
   - Selection is the working scope intersected with each given filter type.
   - The memory decision is computed only for rows that pass the cheaper filters, or for every candidate row when `--memory-decision` is given, because the filter needs the decision.
   - Memory is matched with `MemoryMatcher` at the pinned revision, so plan routes equal `memory lookup --revision R` decisions by construction.
5. **Classify.** Each selected row is classified, in this order, as:
   - excluded: quarantined, or an `UNRESOLVED` path
   - preserved: supplied and mode `fill-missing`
   - scheduled, with route `MEMORY` (`REUSABLE`), `PROVIDER`, or `UNMATCHED` (memory-only)
6. **Bind the items.** Each scheduled row gets its unit, applicable glossary entries and context hash (D4).
7. **Rank** (D3), then **project** (D3), then **estimate** (D5), then **digest** (D6).

### D3 — Credit, ranking and projection

`PathGraph` keeps, for each row, its missing count capped at 2 and, when the count is exactly 1, the index of the one missing node. Filling gap `g` walks `g`'s subtree with the child index. Each descendant (and `g` itself) decrements its missing count. A row that drops to 1 learns its single missing node by walking its ancestor chain (at most depth 12); a row that drops to 0 is complete. Credit is a counter per gap, maintained on these transitions. The total work is bounded by the sum of subtree sizes over the filled gaps, which is at most rows × depth (about 2–3 M steps on the real file).

**Rounds.**
- Round 0 fills the `MEMORY` items.
- Each later round takes the top `rank-batch-size` remaining items with a selection over the current credits (a priority queue with lazy invalidation), using the specified comparator: credit descending, depth, native ID with integers before text, then row key.
- The round's items are filled, which updates the credits.
- The `source` priority uses one ranking pass with source order as the comparator. It still fills in order, so each item's credit is defined.

`UNMATCHED` items in memory-only plans are ranked the same way. Their order is useful for a later run, but they are never assumed filled for the "after memory" projection.

**Projection.** The projection counts completed rows directly:
- complete now: missing count 0 at the start
- after the `MEMORY` items: after round 0
- after the whole plan: after the last round

It counts in the reporting scope, which is the working scope or all scopes. Because rows are counted and credits are not, overlapping blocked paths can never be double counted.

The same counters are kept for rows with a resolved, eligible remedy link. On the real snapshot the projection after the whole plan in the main scope must equal the rows with a `RESOLVED` or `FLAT` path in that scope minus those blocked by unscheduled gaps. The opt-in test reconciles this.

**Alternative:** a single static sort by initial credit. Rejected, because it starves deep subtrees: their credit appears only after their ancestors are filled. `docs/translation-strategies.md` requires recalculation.

**Alternative:** rank by the full blocked-subtree size. Rejected, because overlapping subtrees would be summed, and the strategy forbids that.

### D4 — Units, glossary applicability and context hash

`tu-id-v1` is the SHA-256 of the `canon-v1` list `["tu-id-v1", sourceLanguage, targetLanguage, strategy, ancestorTexts…, sourceText]`, with every text verbatim. `TREE_LABEL` includes the ancestor texts from the root to the parent. `FLAT_PATH` includes none. Using verbatim texts, rather than `tm-key-v1` normalization, means two rows share a unit only when a provider would receive byte-identical input. The target language is always `ru` in M3.

`gloss-apply-v1` compares the following:
- the entry's case-folded term key with the row's `TermTokenizer` word sequence (a contiguous match)
- the dataset, which must be absent or equal
- the chapter-context key with the case-folded `tm-key-v1` key of the root source text, which must be absent or equal. A `FLAT` row never matches an entry that has a chapter context.

Approved entries active at the pinned version are loaded once and indexed by the first word of the term.

The item context hash is the SHA-256 of `canon-v1` over:
- `"tp-ctx-v1"` and the unit ID
- the sorted applicable entry IDs
- the memory decision and tier
- the SHA-256 of the item's canonical memory lookup result

The lookup result is the same object `memory lookup --jsonl` prints, which is reproducible at the pinned revision. M5 will compare this hash to decide whether a result is stale.

**Storage of memory dependencies.** `MEMORY` items store their reusable form text and support evidence IDs, because M5 applies them. Other items store only the decision, the tier and the lookup-result digest. Their full form and evidence lists can be reproduced with `memory lookup --revision R --row <key>`. This keeps hint-heavy plans small.

### D5 — Estimates (`estimate-v1`)

**Volumes.**
- Units are deduplicated per route before code points are counted.
- Request groups key on the verbatim ancestor chain. Grouping is in plan order: a group opens at its first unit's position and fills with later units of the same context.
- Splitting follows `maxItemsPerRequest` and `maxCodePointsPerRequest`. The group's context is counted once per request; the reported "context code points" are counted once per group, and billing uses the per-request value.
- A unit whose source and context exceed the code point limit forms its own request and is counted as oversized.

**Profile.** The profile is JSON of the following form (all decimals as strings):

```json
{
  "format": "repertory-estimate-profile",
  "formatVersion": 1,
  "batching": { "maxItemsPerRequest": 50, "maxCodePointsPerRequest": 20000 },
  "assumptions": { "highRiskShare": "0.10", "repairShare": "0.05", "maxRepairAttempts": 2 },
  "roles": {
    "translation": {
      "provider": "example-mt", "model": "example",
      "price": { "unit": "CHARACTER", "currency": "EUR", "effectiveDate": "2026-12-01", "perMillion": "20.00" },
      "contextBilled": false
    },
    "verification": {
      "provider": "example-llm", "model": "example",
      "price": { "unit": "TOKEN", "currency": "USD", "effectiveDate": "2026-12-01",
                 "inputPerMillion": "1.00", "outputPerMillion": "4.00" },
      "tokens": { "codePointsPerToken": "3.0", "outputCodePointRatio": "1.3",
                  "requestOverheadTokens": 400, "itemOverheadTokens": 20, "outputTokensPerItem": 80 }
    },
    "repair": { "…": "same shape as a role" }
  }
}
```

**Optional sections.** Every section is optional. A role that is absent makes its cost `UNKNOWN (NO_ROLE:<role>)`, and an absent assumption gives `MISSING_ASSUMPTION:<name>`. A present but malformed value is rejected (exit 3).

**Sampling.** The sampling constants (2 %, minimum 20, maximum 200) come from `docs/translation-quality.md` and are fixed inside `estimate-v1`. Changing them needs a new rule version.

**Verification and repair.**
- Verification input is the translation input plus the estimated output.
- Repair is one translation and one verification per attempt.

**Monetary arithmetic.** All money uses `BigDecimal` with exact multiplication. Each cost line is rounded up (`RoundingMode.CEILING`) to scale 6. Totals are sums of the rounded lines, so they are reproducible. Token counts round up to integers.

**No built-in prices.** The repository ships `examples/estimate-profile.example.json`. Its provider and model names are placeholders and its prices are marked fictitious in a top-level `"note"` field. Format version 1 allows an optional `note` string for exactly this purpose. No real price is committed, because prices change, and citing them would assert provider facts that M4 must verify.

**Alternative:** fetch current prices. Rejected, because planning is offline (ADR-006).

**Alternative:** use a tokenizer library for token counts. Rejected, because it adds a dependency, depends on the model, and is still an estimate. Explicit ratios are honest and reviewable.

### D6 — Plan identity and idempotency

`tp-id-v1` is the SHA-256 of `canon-v1` over two parts:
- the canonical definition: snapshot reference, mode, memory-only flag, sorted and normalized filters, priority, batch size, memory revision, glossary version, profile SHA-256 or none, budget or none, and every rule version (`term-match-v1`, `gloss-apply-v1`, `tu-id-v1`, `tp-ctx-v1`, `tm-key-v1`, `agree-v1`, `upstream-v1`, `estimate-v1`)
- the ordered list of `(rowKey, route, unitId, contextHash, round, credit)`

Preview prints this digest. `plan create` computes the digest under the lock. If a published plan has that digest, it reports `ALREADY_PLANNED` with the existing ID and writes nothing (it does not even stage). The plan ID is an integer that is never reused (`AUTOINCREMENT`); the digest is the identity.

Defaults are resolved before digesting: with no `--memory-revision`, the latest revision is pinned. So "the same command later" yields a different digest whenever memory or the glossary changed. That is intended and visible.

### D7 — Storage (migration V004)

| Table | Key | Contents |
|---|---|---|
| `translation_plan` | `plan_id` (`AUTOINCREMENT`) | unique `plan_digest`; `status` (`STAGING`, `PUBLISHED`); `snapshot_id` (FK); `dataset_id`; `snapshot_ref`; `mode`; `memory_only`; `priority`; `rank_batch_size`; `target_language`; `memory_revision`; `glossary_version`; `definition_json` (canonical definition, D6); `profile_sha256`; `profile_json` (parsed and canonical, or null); `report_json` (the computed report without volatile fields); `dispatchable` and `dispatch_block_reason`; `created_at` |
| `translation_unit` | `unit_id` | `source_language`, `target_language`, `strategy`, `source_text`, `context_json`, `source_code_points`, `context_code_points`; insert-if-absent; never updated or deleted |
| `plan_item` | `(plan_id, position)` | unique `(plan_id, row_key)`; `snapshot_id`, `row_key` (composite FK to `source_rubric`); `unit_id` (FK); `route`; `label_state`; `memory_decision`; `memory_tier`; `memory_result_sha256`; `reuse_text` and `reuse_evidence_json` (only for `MEMORY`); `glossary_entries_json`; `context_hash`; `round`; `credit` |

**Staging and publication.**
- Creation inserts a `STAGING` plan row, then items and units in batches of 5,000, each in its own short transaction, then flips the status to `PUBLISHED` in one short transaction.
- Readers filter to `PUBLISHED`.
- Recovery (D10 of M2) gains one step: it deletes the `plan_item` rows of `STAGING` plans in batches, then the plan rows, checking the status in each deleting transaction.
- Units are content-addressed immutable values and are never deleted. An orphan unit left by a killed creation is harmless and is reused by the next plan with the same unit. This keeps recovery from ever touching a row that a published plan references.

**Report.** `plan show` renders from `report_json` and the item rows, so its output is byte-identical for the plan's lifetime. The "latest memory revision" and "latest glossary version" fields are read live and printed in a separate `currency` section. That section is excluded from the stored report, so the stored report stays byte-identical while `currency` reflects later changes.

**Alternative:** recompute the items on `show` from the pinned versions. Rejected, because it is slower, and a stored plan must survive later snapshot or memory recovery bugs unchanged.

### D8 — CLI

`plan preview|create` take the options listed in the spec. `--chapter` and `--state` values are normalized (deduplicated and sorted) for the digest. `--budget` parses `^[A-Z]{3}:[0-9]+(\.[0-9]+)?$`.

**Text output** gives these sections:
- selection
- routes
- paths
- first round
- estimate
- dispatch
- notices

**JSON output** uses the same sections with stable names. **JSONL output** prints the items only.

The commands are added to `CommandFactory`. Help text includes an example of a preview, a memory-only preview and a profile-based preview.

### D9 — Glossary preview

`GlossaryPreviewService` handles `--preview` on `approve`. It runs the same validation as approval, without the lock: language pair, duplicate active entry and term words. It then builds the hypothetical entry and evaluates `gloss-apply-v1` over the rows of each applicable published snapshot in scope, streaming with `SnapshotRowSource`.

For stored plans, it reads each published plan's items of the affected snapshots. An item is affected when its stored applicable entries plus or minus the entry would differ. That holds when the entry applies to the item's row under the plan's pinned version semantics and the entry is not already listed (approve), or when the entry is listed (retire).

The preview never opens a write transaction. It needs V004 to read plans; on an unmigrated workspace it exits 3, like other readers.

### D10 — Tests and fixtures

- **Domain unit tests.**
  - filter intersection and union
  - native-ID ambiguity (duplicate rows, and integer vs text)
  - `term-match-v1` edges
  - `gloss-apply-v1` (dataset, chapter context, flat rows)
  - `tu-id-v1` golden value and verbatim sensitivity
  - `PathGraph` missing counts
  - credit examples from the specs, rounds with batch sizes 1 and 100, and comparator ties
  - projection with two gaps in one round
  - every estimate example in the specs: code points with supplementary characters, request splitting, oversized units, character and token pricing, the sample bounds 20, 200 and the cap, repair bounds, rounding up, unknown propagation, per-currency totals and budget results
  - strict profile parsing
- **Fixtures.**
  - Reuse `src/test/resources/memory/*` and the memory Synthesis fixture.
  - Add a small path-priority JSONL fixture `plan-tree.jsonl` covering: the PRD "existing localization" example (root, missing parent, labeled child), two gaps in one round, a deep chain, duplicate native IDs, integer and text native IDs, a quarantined subtree and siblings sharing context.
  - Add `src/test/resources/planning/profile-*.json` with fictitious prices.
- **SQLite tests.**
  - V004 on a fresh workspace and on an M2 workspace
  - staging invisibility
  - batches over 5,000 items (generated synthetic rows)
  - recovery of a staging plan by another mutating command, with published plans and units byte-identical
  - append-only behavior: later rejections, policy changes, glossary changes and imports leave the plan rows identical
- **CLI tests.**
  - every scenario in the specs
  - byte-identical repeated preview `--jsonl`
  - preview and `show` leave the workspace byte-unchanged
  - preview and create give the same digest
  - `ALREADY_PLANNED`
  - exit codes 2 and 3
  - a packaged-JAR `plan preview --json`
- **Lifecycle tests.**
  - `plan create` refused under a held lock, with the workspace unchanged
  - a separate-process `plan create` killed after its first committed batch, as in `MemoryLifecycleIT`, then recovered
- **Network isolation.** The Linux CI network-isolated job already runs the whole suite. The plan CLI tests run there.
- **Opt-in `SynthesisLocalSnapshotIT`.** It gains a planning section on the real snapshot in a temporary workspace:
  - **Main-scope fill-missing preview with the example profile.** Assert items + excluded + preserved = selected rows of the main scope. Assert that the scheduled gaps equal the coverage gap count minus quarantined gaps, and that the `MEMORY` items equal the lookup's `REUSABLE` count at the same revision. Report the routes, units, code points, context code points, requests, the first-round item count, code points and summed credit (printed next to the discovery figures 851 and 6,864, not asserted), the projected paths, the durations and the peak heap.
  - **`plan create` and repeated `create`.** Assert `ALREADY_PLANNED`. Report the creation duration and the workspace size growth.
  - **Sleep preview by its chapter ID**, read from `source_chapter` by name in the test. Report it next to the discovery figures (587 gaps, 9,206 code points).
  - **Source integrity.** Assert that the input SHA-256 and the content digest are unchanged.

  It prints counts and timings only and sets no performance thresholds.

## Risks / Trade-offs

- [Memory can fill only about 0.5 % of the Synthesis gaps, so plans look provider-heavy] → This is the honest consequence of the conservative M2 caps. M7 decides on relaxing them with evidence. The plan reports `SUGGESTION` and `HINT` counts so that the potential is visible.
- [Code points differ from the provider's billed characters (UTF-16 units, whitespace, context billing)] → This is stated in every estimate. `contextBilled` is explicit, and M4 verifies the counting rules and can add rule `estimate-v2`.
- [Token ratios for Russian output are guesses] → They are explicit profile assumptions; a missing ratio makes the cost unknown, never zero. M7 measures the actual usage.
- [Request grouping differs from M5's real batching] → The requests are labeled as an estimate. The upper bound covers the verification and repair volume, not the batching overhead, and the docs say so.
- [Pinning "latest" makes identical commands produce different plans over time] → This is intended. The digest exposes it, and `plan show` reports newer versions.
- [Plans accumulate: each real plan adds about 55k item rows] → This is acceptable (a few MiB per plan). Deletion is out of scope and listed as future work.
- [Orphan units after a killed creation] → They are harmless immutable rows, and later plans reuse them. They are documented.
- [Holding the lock while computing a full plan blocks other writers for tens of seconds on the real file] → Writers fail fast with exit 3. Preview takes no lock, and the duration is measured by the opt-in test.
- [Glossary preview scans every applicable snapshot] → It streams and is read-only; its duration on the real file is reported, not optimized.
- [Unscheduled gaps outside the selection keep blocking paths] → Projection reports this exactly. The filters are the user's choice.

## Migration Plan

V004 is applied by the next mutating command, `plan create` or any M1 or M2 mutation. Reading commands refuse a pending migration with exit code 3 and name a mutating command, as M1 specifies. This includes `plan preview`, `plan show`, `plan list` and glossary preview. Rollback means restoring the workspace file. V004 adds tables only, and source and memory tables are unchanged.

## Open Questions

- Whether M5 batches requests by priority round or by shared context may change `estimate-v1` grouping. This is deferrable: a new estimate rule version would not change the stored plans.
