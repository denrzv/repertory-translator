# Design

## Context

### What M1 and M2 provide

M1 and M2 already provide everything planning reads:
- published snapshots with `rubric_path` (path kind, `ancestors_json`, depth, eligibility), supplied labels and the three rights decisions (external processing, cross-dataset reuse, redistribution)
- coverage rules for gaps and complete paths
- memory lookup at a pinned published revision, with byte-identical historical output (`MemoryMatcher`, `LookupService`, `SnapshotRowSource`). Each lookup result lists target forms with their supporting evidence IDs, and each evidence entry records the rights of its source snapshot.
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
- **Rights.** Every real plan is not dispatchable until the owner grants external processing. That flag must be visible. Estimates must still be useful, so they are computed under an explicit hypothesis that the target snapshot's external processing is authorized (D5, D6).
- **Hints.** About 24k gaps carry `HINT` or `SUGGESTION` forms. If transmitted, they change the provider input and the cost, so the estimate must count them and the plan must not assume that equal units mean equal inputs (D4).

## Goals / Non-Goals

**Goals:**
- One deterministic planning function serves preview and create. Create only persists its result.
- A plan carries enough pinned inputs to be reproduced and audited without the original profile file or the latest memory state.
- Every count reconciles: selected = scheduled + preserved + excluded, and the scheduled routes add up to the items.
- Every estimate component is either computed from stated inputs, provably zero, or `UNKNOWN` with a reason. Nothing missing silently becomes zero.

**Non-Goals:**
- Executing, batching for real dispatch or reserving budget (M5). Requests are an estimate grouping only.
- A request cache or provider-specific dispatch (M5, M4). The effective-input identity (D4) is not a cache key.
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
  - `HintSelection` (`tm-hint-v1`) and `EffectiveInput` (`tp-input-v1`)
  - `DispatchEligibility` (`tp-elig-v1`)
  - `Route`, `PlanItem`
  - `PathGraph` (parents, gap flags, exact missing counts)
  - `PathRanker` (credit and rounds)
  - `PathProjection` (stages and per-round cumulative counts)
  - `PlanDigest` (`tp-id-v1`)
- **`domain.estimate`**:
  - `EstimateProfile` and its parsed records
  - `Money` (`BigDecimal` and currency, rounding up to scale 6)
  - `VolumeModel` (per-item component code points)
  - `RequestGrouper`, `TokenModel`, `VerificationPopulation`
  - `Estimator` (`estimate-v1`)
  - `CostLine` (a known amount, `ZERO_NO_OPERATIONS`, `BLOCKED_BY_RIGHTS`, or `UNKNOWN` with a reason)
- **`application.planning`**:
  - `PlanService` (`preview` and `create` share `computePlan`)
  - `PlanQueryService` (`show` and `list`)
  - `GlossaryPreviewService` (D10)
  - ports `PlanStore` (writes under the lock), `PlanQueries` (reads) and `ProfileReader`
  - reuses `application.memory.SnapshotRowSource` and `MemoryMatcher`, and the `application.glossary` queries and approval validation
- **`adapter.out.sqlite`**: `SqlitePlanStore`, `SqlitePlanQueries`, migration V004.
- **`adapter.out.filesystem`**: `JsonProfileReader`. It reads the profile once into memory (at most 1 MiB), hashes the bytes it read, and parses those bytes strictly with Jackson. The file is opened read-only.
- **`adapter.in.cli`**: the `PlanCommand` group (`preview`, `create`, `show`, `list`) and a `--preview` option on `glossary approve` and `glossary retire`.

Dependency direction: `application.planning → application.memory` and `application.planning → application.glossary`, never the reverse. The glossary preview needs both glossary validation and stored plans, so it lives in `application.planning` (`GlossaryPreviewService`), and the existing `glossary approve|retire` CLI commands call it when `--preview` is given. `GlossaryService` exposes its approval and retirement validation as a side-effect-free method, so preview and the real change refuse identically. A new ArchUnit rule asserts that `application.memory` and `application.glossary` do not depend on `application.planning`.

**Alternative:** put planning inside `application.memory`. Rejected, because planning owns its own lifecycle, tables and estimates.

### Translation scope

Plans translate rubric and symptom labels only: the rows of the snapshot. Remedy names, remedy abbreviations, native identifiers, grades and rubric-remedy relationships never become items, units or effective-input content, and planning never writes to their tables. `source_remedy_link` is read only to flag rows for the remedy-linked projection.

### D2 — Computing a plan

`computePlan` is a pure pipeline over streamed rows. It runs the same way for preview and create.

1. **Resolve the inputs.**
   - snapshot and its rights, as in coverage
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
6. **Bind the items.** Each scheduled row gets its unit, applicable glossary entries, transmitted hints, effective input, eligibility and context hash (D4, D5).
7. **Rank** (D3), then **project** (D3), then **estimate** (D6), then **digest** (D7).

### D3 — Credit, ranking and projection

**Exact missing counts.** `PathGraph` keeps, for each row, its exact missing count as an `int` (never capped) and, when the count is exactly 1, the index of the one missing node. The missing set of a row is a subset of its ancestor chain plus itself, so the count is at most depth + 1 (13 on the real file).

Filling gap `g` walks `g`'s subtree with the child index. Each descendant (and `g` itself) decrements its count by one:
- `k → k−1` with `k−1 ≥ 2`: no credit change.
- `2 → 1`: the row finds its single missing node by walking its ancestor chain (at most depth 12) and increments that node's credit.
- `1 → 0`: the row decrements the credit of its former single missing node (which is `g`) and is complete.

Credit is a counter per gap, maintained only on these transitions. The total work is bounded by the sum of subtree sizes over the filled gaps, which is at most rows × depth (about 2–3 M steps on the real file).

**Why exact.** A count capped at 2 would turn a row with three gaps into "two gaps" and, after one fill, into a wrong "sole gap", crediting the wrong node and projecting a completion that cannot happen. The path-priority spec has a three-gap scenario that a capped count fails.

**Rounds.**
- Round 0 fills the `MEMORY` items.
- Each later round takes the top `rank-batch-size` remaining items with a selection over the current credits (a priority queue with lazy invalidation), using the specified comparator: credit descending, depth, native ID with integers before text, then row key.
- The round's items are filled, which updates the credits.
- The `source` priority uses one ranking pass with source order as the comparator. It still fills in order, so each item's credit is defined.

**Unscheduled gaps.** A gap that is not scheduled (outside the selection, excluded, or preserved in another mode) is never filled. Rows below it keep a missing count of at least 1 for the whole plan, so scheduled gaps below it earn no credit from those rows and those rows never count as complete.

**Incremental equals full recomputation.** After every round, the incrementally maintained counts, single missing nodes and credits must equal a full recomputation from the filled set. A property test checks this on generated trees (deep chains, unscheduled ancestors, several gaps per path, batch sizes 1 and 100).

**Projection stages.** The projection counts completed rows directly, in the reporting scope (the working scope or all scopes):

| Stage | Assumed filled | Basis |
|---|---|---|
| `CURRENT` | nothing | `OBSERVED` |
| `AFTER_MEMORY` | `MEMORY` items (round 0) | `ASSUMES_MEMORY_APPLIED` |
| `AFTER_PLAN` | `MEMORY` and `PROVIDER` items | `ASSUMES_MEMORY_APPLIED_AND_PROVIDER_ITEMS_FILLED` |

`UNMATCHED` items are never assumed filled in any stage. In a memory-only plan there are no `PROVIDER` items, so `AFTER_PLAN` equals `AFTER_MEMORY` by construction.

A memory-only plan still ranks its `UNMATCHED` items in rounds, so their order is useful for a later run. That ranking assumes each round's `UNMATCHED` items are filled. Their recorded credits and the extra figure `HYPOTHETICAL_UNMATCHED_FILLED` (complete paths if every `UNMATCHED` item were filled) are labeled as hypothetical and are kept out of `AFTER_PLAN`.

Because rows are counted and credits are not, overlapping blocked paths can never be double counted. The same counters are kept for rows with a resolved, eligible remedy link. `PathProjection` also exposes the cumulative complete count after each round. The CLI does not print it; the opt-in real-snapshot test uses it (D11).

On the real snapshot, `AFTER_PLAN` in the main scope must equal the rows with a `RESOLVED` or `FLAT` path in that scope minus those still blocked by unscheduled gaps. The opt-in test reconciles this.

**Alternative:** a single static sort by initial credit. Rejected, because it starves deep subtrees: their credit appears only after their ancestors are filled. `docs/translation-strategies.md` requires recalculation.

**Alternative:** rank by the full blocked-subtree size. Rejected, because overlapping subtrees would be summed, and the strategy forbids that.

### D4 — Units, glossary applicability, hints and effective inputs

**Translation unit.** `tu-id-v1` is the SHA-256 of the `canon-v1` list `["tu-id-v1", sourceLanguage, targetLanguage, strategy, ancestorTexts…, sourceText]`, with every text verbatim. `TREE_LABEL` includes the ancestor texts from the root to the parent. `FLAT_PATH` includes none. The target language is always `ru` in M3. The unit identifies *what is translated*. It deliberately excludes glossary entries and hints, so the same unit can be sent with different supporting material in different plans.

**Glossary applicability.** `gloss-apply-v1` compares the following:
- the entry's case-folded term key with the row's `TermTokenizer` word sequence (a contiguous match)
- the dataset, which must be absent or equal
- the chapter-context key with the case-folded `tm-key-v1` key of the root source text, which must be absent or equal. A `FLAT` row never matches an entry that has a chapter context.

Approved entries active at the pinned version are loaded once and indexed by the first word of the term. Glossary entries are owner terminology decisions, not dataset content. Their source term and chapter context already occur in the item's own text, so transmitting an applicable entry needs no extra dataset right.

**Transmitted hints (`tm-hint-v1`).** For an item whose memory decision is `SUGGESTION` or `HINT`, the transmitted hints are the target forms of its lookup result, in lookup order, at most 3. A form is transmitted only when every supporting evidence entry of that form permits external processing (D5). A form that fails this check is excluded and counted as `HINT_EXCLUDED_BY_RIGHTS`. Evidence itself is never changed. `CONFLICT`, `NO_MATCH` and `REUSABLE` items transmit no hints (a `MEMORY` item is not translated). Only the form text is transmitted, never evidence IDs or other evidence fields.

**Effective input (`tp-input-v1`).** The effective input is everything a provider would receive for the item under M3's provider-independent assumptions. Its identity is the SHA-256 of `canon-v1` over:
- `"tp-input-v1"` and the unit ID
- the transmitted glossary entries, sorted by entry ID, each as `(entryId, sourceTerm, targetTerm)`
- the transmitted hint form texts, in order

Two items with the same unit ID can have different effective inputs, for example in plans pinned to different glossary versions. Estimation counts volumes once per distinct effective input, not per unit. The effective-input identity is a planning and estimation identity only. It is not a request-cache key; M5 defines cache identity separately, including the provider, model and request settings.

**Context hash.** The item context hash is the SHA-256 of `canon-v1` over:
- `"tp-ctx-v1"`, the unit ID and the effective-input ID
- the sorted applicable entry IDs
- the memory decision and tier
- the SHA-256 of the item's canonical memory lookup result
- the item's eligibility values (D5)

The lookup result is the same object `memory lookup --jsonl` prints, which is reproducible at the pinned revision. M5 will compare this hash to decide whether an item is stale.

**Storage of memory dependencies.** `MEMORY` items store their reusable form text and support evidence IDs, because M5 applies them. Other items store the decision, the tier, the lookup-result digest and their effective-input ID. Their full form and evidence lists can be reproduced with `memory lookup --revision R --row <key>`. Effective inputs are stored once, content-addressed (D8). This keeps hint-heavy plans small.

### D5 — Dispatch eligibility (`tp-elig-v1`)

Eligibility is evaluated per item and per operation. It is a planning-time statement over pinned inputs and never authorizes a dispatch.

| Operation | Applies to | `ELIGIBLE` when | Otherwise |
|---|---|---|---|
| local apply | `MEMORY` | always (nothing is transmitted) | — |
| remote translation | `PROVIDER` | the target snapshot's external processing is `PERMITTED` | `BLOCKED:EXTERNAL_PROCESSING_NOT_PERMITTED` |
| remote verification | `PROVIDER`, `MEMORY` | not memory-only, the target snapshot permits external processing, and for a `MEMORY` item every supporting evidence entry of the reused form permits external processing | `BLOCKED:REMOTE_VERIFICATION_DISABLED`, `BLOCKED:EXTERNAL_PROCESSING_NOT_PERMITTED` or `BLOCKED:EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED` |

Operations that do not apply to a route are `NOT_APPLICABLE` (for example, remote translation of an `UNMATCHED` item).

**Rights of transmitted content.** Content is checked against the right of the source it comes from:
- the item's source and ancestor texts: the target snapshot's external-processing right
- transmitted hint forms and reused forms: the external-processing right recorded on each supporting evidence entry
- glossary entries: owner decisions, see D4

Cross-dataset reuse is a different right. Evidence that the lookup may *use* for a row (its reuse scope permits the dataset) can still be forbidden to *transmit*. Such evidence keeps influencing the local decision and route, but its forms are excluded from the effective input.

**Estimation hypothesis.** A snapshot that is not permitted would make every remote operation blocked, and the estimate useless. Effective inputs and estimates are therefore computed as if the target snapshot's external processing were `PERMITTED`. Evidence entries from the target snapshot carry the same rights as the snapshot (M2 enforces this), so they follow the same hypothesis. Evidence from every other snapshot or bundle uses its recorded right. The report names this basis (`TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED`) whenever the target snapshot is not permitted, and every output that shows such an estimate repeats, in the same section, that the plan is not dispatchable and that the estimate grants no permission to send. The hypothesis was chosen over the alternatives on purpose: strict evaluation would turn every blocked operation into `ZERO_NO_OPERATIONS`, which reads as "free", and withholding estimates would leave every real plan, including the requested real-snapshot cost evidence, without figures. The reviewer accepted it with these invariants: hypothetical estimates never grant dispatch authorization; recorded rights and item eligibility are unchanged; evidence from other snapshots keeps its rights; `ZERO_NO_OPERATIONS` means genuinely absent operations, never permission blocks; and real datasets are never registered with artificial `PERMITTED` rights to obtain estimates.

**Plan level.** The plan is `dispatchable` when it has at least one `PROVIDER` item and every `PROVIDER` item's remote translation is `ELIGIBLE`. Otherwise it records the reason: `NO_PROVIDER_ITEMS` (including memory-only plans) or `EXTERNAL_PROCESSING_NOT_PERMITTED`. The report also counts items per operation and eligibility value.

**Handoff to M5.** A stored plan records eligibility at its pinned inputs only. Before dispatching anything from a plan, M5 must:
- re-read the target snapshot's current rights and the current memory revision
- drop any transmitted hint or reused form whose evidence has since been rejected, invalidated or lost its external-processing right, and recompute the affected effective inputs and context hashes
- check the glossary entries for retirement
- treat any item whose recomputed context hash differs as stale

The plan report states this with the notice `PLANNING_TIME_ELIGIBILITY_ONLY`. M3 adds no dispatch path, so this requirement is documented for M5 and carried by the stored context hash.

### D6 — Estimates (`estimate-v1`)

All estimates are offline and provider-independent. They are never bills and never billing bounds.

**Volume components.** For each scheduled item, `VolumeModel` derives code-point counts:

| Component | Definition | Needs |
|---|---|---|
| `SOURCE` | code points of the verbatim source text | — |
| `CONTEXT` | code points of the verbatim ancestor texts (0 for `FLAT_PATH`) | — |
| `GLOSSARY` | sum over transmitted entries of source-term plus target-term code points | — |
| `HINTS` | sum of the transmitted hint form code points | — |
| `OUTPUT` | expected output: `ceil(SOURCE × outputCodePointRatio)` | `outputCodePointRatio` |
| `CANDIDATE` | the text a verifier or repair receives: `OUTPUT` for `PROVIDER` items, the reused form's code points for `MEMORY` items | `outputCodePointRatio` for `PROVIDER` items |

Prompt and schema overhead is not a code-point component. Token roles state it as `requestOverheadTokens` and `itemOverheadTokens`. Character roles bill only the components they list.

**Translation population.** The distinct effective inputs of the `PROVIDER` items, each counted once at its first plan position.

**Request groups.** Translation requests key on the verbatim ancestor chain. Grouping is in plan order: a group opens at its first effective input's position and fills with later ones of the same context. Splitting follows `maxItemsPerRequest` and `maxCodePointsPerRequest`. A request's code points are its context once plus `SOURCE + GLOSSARY + HINTS` of each item. The reported "context code points" are counted once per group; billing uses the per-request value. An item whose request would exceed the code point limit on its own forms its own request and is counted as oversized.

**Verification population.** A verification subject is a distinct `PROVIDER` effective input, or a distinct `(unit, reused form)` of a `MEMORY` item, whose remote verification is not blocked under the estimation hypothesis (D5). `N` is the number of subjects. Subjects whose verification is blocked are counted by reason and excluded from `N`. `N` can therefore never exceed the number of verification-eligible items.

**Verification and repair counts.** The policy constants come from `docs/translation-quality.md` and are fixed inside `estimate-v1`: baseline 2 %, minimum 20, maximum 200, capped by the population, with every high-risk item verified in addition. All roundings are `ceil` to an integer.

| Quantity | Expected scenario | Conservative scenario |
|---|---|---|
| high-risk `H` | `ceil(highRiskShare × N)`, at most `N` | — |
| baseline target `B` | `min(200, max(20, ceil(0.02 × N)))` | — |
| baseline sample `S` | `min(B, N − H)` (drawn from items not already high-risk) | — |
| verified `V` | `H + S` (≤ `N`) | `N` |
| repaired items `R` | `ceil(repairShare × V)` | `V` |
| repair attempts `A` | `R × maxRepairAttempts` | `R × maxRepairAttempts` |

Each repair attempt is one repair operation and one verification of the repaired output. With `N = 0`, every count is 0.

| `N` | `highRiskShare` | `H` | `B` | `S` | `V` |
|---|---|---|---|---|---|
| 0 | any | 0 | 20 | 0 | 0 |
| 1 | 0 | 0 | 20 | 1 | 1 |
| 10 | 0.1 | 1 | 20 | 9 | 10 |
| 300 | 0 | 0 | 20 | 20 | 20 |
| 50 | 1 | 50 | 20 | 0 | 50 |
| 1,000 | 0.99 | 990 | 20 | 10 | 1,000 |
| 55,318 | 0 | 0 | 200 | 200 | 200 |
| 55,318 | 0.1 | 5,532 | 200 | 200 | 5,732 |

**Volumes of sampled operations.** M3 cannot know which subjects will be sampled. For a count `C` of operations over a population of `N` subjects, each component's volume is `ceil(C × Σcomponent / N)`, the population mean scaled to `C`. When `C = N` this is the exact sum. Requests for verification and repair are `max(ceil(C / maxItemsPerRequest), ceil(inputCodePoints / maxCodePointsPerRequest))`. Verification and repair inputs carry the full context per item, because sampled items do not share request groups.

| Role | Input components | Output |
|---|---|---|
| translation | `SOURCE`, `CONTEXT` (per request), `GLOSSARY`, `HINTS` | `OUTPUT` |
| verification | `SOURCE`, `CONTEXT`, `GLOSSARY`, `CANDIDATE` | `outputTokensPerItem` per item |
| repair | `SOURCE`, `CONTEXT`, `GLOSSARY`, `HINTS`, `CANDIDATE` | `OUTPUT` |

**Pricing a role.**
- `CHARACTER`: billed characters are the sum of the role's input components that are listed in its required `billedComponents`. Cost = billed characters × price per million.
- `TOKEN`: input tokens = `ceil(input code points / codePointsPerToken) + requestOverheadTokens × requests + itemOverheadTokens × items`. Output tokens = `ceil(OUTPUT code points / codePointsPerToken) + outputTokensPerItem × items`; the verification output is `outputTokensPerItem × items` only. Cost = input tokens × input price + output tokens × output price, per million; the two exact charges are added before the line is rounded.

**Zero, known and unknown.** Each cost line is evaluated in this order:
1. If no operation exists at all, neither eligible nor blocked by rights, the line is `ZERO_NO_OPERATIONS`. It has no currency and needs no price or assumption. Examples: every provider line of a memory-only plan (the mode, not a right, removes them); verification with no `PROVIDER` or `MEMORY` items; repair with `maxRepairAttempts` 0, even when every verification subject is blocked by rights (the configuration, not a right, removes the repair operations).
2. If operations exist but every one is blocked by rights, the line is `BLOCKED_BY_RIGHTS`, with the blocked count and reasons and no currency. A permission block is never reported as zero. When only some subjects are blocked, the line is costed over the eligible ones and states the count it excludes.
3. Otherwise, if any price, role, assumption or batching limit the line needs is missing, the line is `UNKNOWN` with every missing name as a reason (`NO_PROFILE`, `NO_ROLE:<role>`, `MISSING_ASSUMPTION:<name>`, `MISSING_BATCHING:<name>`).
4. Otherwise it is a known amount in the role's currency.

Volumes follow the same rule: a code-point component that needs `outputCodePointRatio` is `UNKNOWN` without it, while the other components are still reported. The conservative scenario needs no shares, so it can be known while the expected scenario is unknown.

**Scenarios, not bounds.** The report gives an `EXPECTED` scenario (from the shares) and a `CONSERVATIVE` scenario (every subject verified and repaired `maxRepairAttempts` times). Translation lines are the same in both. Neither scenario is a guaranteed bound on billing: providers may count characters or tokens differently, retries and batching differ, and the ratios are assumptions. The report states `NOT_A_BILLING_BOUND`.

**Profile.** The profile is JSON of the following form (all decimals as strings):

```json
{
  "format": "repertory-estimate-profile",
  "formatVersion": 1,
  "note": "FICTITIOUS PRICES for tests and examples only",
  "batching": { "maxItemsPerRequest": 50, "maxCodePointsPerRequest": 20000 },
  "assumptions": { "outputCodePointRatio": "1.3", "highRiskShare": "0.10",
                   "repairShare": "0.05", "maxRepairAttempts": 2 },
  "roles": {
    "translation": {
      "provider": "example-mt", "model": "example",
      "price": { "unit": "CHARACTER", "currency": "EUR", "effectiveDate": "2026-12-01", "perMillion": "20.00" },
      "billedComponents": ["SOURCE"]
    },
    "verification": {
      "provider": "example-llm", "model": "example",
      "price": { "unit": "TOKEN", "currency": "USD", "effectiveDate": "2026-12-01",
                 "inputPerMillion": "1.00", "outputPerMillion": "4.00" },
      "tokens": { "codePointsPerToken": "3.0", "requestOverheadTokens": 400,
                  "itemOverheadTokens": 20, "outputTokensPerItem": 80 }
    },
    "repair": { "…": "same shape as a role" }
  }
}
```

**Optional sections.** Every section and field is optional at parse time, so a partial profile is valid. A missing value makes the lines that need it `UNKNOWN` (rule 2 above). A present but malformed value is rejected (exit 3): wrong type, a share outside 0–1, `maxRepairAttempts` above 2, `outputCodePointRatio` or `codePointsPerToken` not positive, a `billedComponents` value that is not a component of that role, or a duplicate component. `tokens` is only allowed on `TOKEN` roles and `billedComponents` only on `CHARACTER` roles.

**Workload coverage.** Each scenario total states `COMPLETE` or `PARTIAL`. It is `PARTIAL` when a line is `BLOCKED_BY_RIGHTS` or excludes blocked subjects, and it then lists the blocked and excluded counts by role and reason and is labeled as the cost of eligible work only. A budget comparison over a `PARTIAL` total gives `EXCEEDS` only if the partial total already exceeds the budget; otherwise `UNKNOWN` with reason `BLOCKED_WORK_EXCLUDED`. A partial estimate is never presented as the cost of the whole requested workload.

**Monetary arithmetic.** All money uses `BigDecimal` with exact multiplication. Each cost line is rounded up (`RoundingMode.CEILING`) to scale 6 once; a `TOKEN` line adds its exact input and output charges before rounding. Token, request, code-point and attempt counts use checked 64-bit arithmetic (`Math.addExact`, `Math.multiplyExact`, `longValueExact`): an overflow raises `UnrepresentableEstimate`, which the planning service reports as rejected input (exit 3), so no wrapped or negative count is ever reported. Currencies are ISO 4217 codes known to `java.util.Currency`. Totals are sums of the rounded lines per currency and scenario, so they are reproducible. A total is `UNKNOWN` when any of its lines is `UNKNOWN`, and the report also gives the known partial sum.

**No built-in prices.** The repository ships `examples/estimate-profile.example.json`. Its provider and model names are placeholders and its prices are marked fictitious in the top-level `note`. No real price is committed, because prices change, and citing them would assert provider facts that M4 must verify.

**Alternative:** fetch current prices. Rejected, because planning is offline (ADR-006).

**Alternative:** use a tokenizer library for token counts. Rejected, because it adds a dependency, depends on the model, and is still an estimate. Explicit ratios are honest and reviewable.

**Alternative:** estimate sampled volumes from the largest subjects. Rejected for the expected scenario as too pessimistic; the conservative scenario already covers every subject.

### D7 — Plan identity and idempotency

`tp-id-v1` is the SHA-256 of `canon-v1` over two parts:
- the canonical definition: snapshot reference, the snapshot's three pinned rights decisions, source and target language, mode, memory-only flag, sorted and normalized filters, priority, batch size, memory revision, glossary version, profile SHA-256 or none, budget or none, and every rule version (`term-match-v1`, `gloss-apply-v1`, `tu-id-v1`, `tm-hint-v1`, `tp-input-v1`, `tp-elig-v1`, `tp-ctx-v1`, `tm-key-v1`, `agree-v1`, `upstream-v1`, `estimate-v1`, `tp-report-v1`)
- the ordered list of `(rowKey, route, unitId, effectiveInputId, remoteTranslation, remoteVerification, contextHash, round, credit)`

Snapshot rights cannot be amended in M1, but pinning them makes the identity self-describing and keeps it correct if a later milestone adds amendment. Evidence rights enter the identity through the effective inputs and eligibility values.

Preview prints this digest. `plan create` computes the digest under the lock. If a published plan has that digest, it reports `ALREADY_PLANNED` with the existing ID and writes nothing (it does not even stage). The plan ID is an integer that is never reused (`AUTOINCREMENT`); the digest is the identity.

Defaults are resolved before digesting: with no `--memory-revision`, the latest revision is pinned. So "the same command later" yields a different digest whenever memory or the glossary changed. That is intended and visible.

### D8 — Storage (migration V004)

| Table | Key | Contents |
|---|---|---|
| `translation_plan` | `plan_id` (`AUTOINCREMENT`) | unique `plan_digest`; `status` (`STAGING`, `PUBLISHED`); `snapshot_id` (FK); `dataset_id`; `snapshot_ref`; `rights_external_processing`, `rights_cross_dataset_reuse`, `rights_redistribution` (pinned); `mode`; `memory_only`; `priority`; `rank_batch_size`; `source_language`; `target_language`; `memory_revision`; `glossary_version`; `definition_json` (canonical definition, D7); `profile_sha256`; `profile_json` (parsed and canonical, or null); `report_format` (`tp-report-v1`); `report_json` (the canonical stored report); `dispatchable` and `dispatch_block_reason`; `created_at` |
| `translation_unit` | `unit_id` | `source_language`, `target_language`, `strategy`, `source_text`, `context_json`, `source_code_points`, `context_code_points`; insert-if-absent; never updated or deleted |
| `effective_input` | `effective_input_id` | `unit_id` (FK); `glossary_json` (transmitted entries); `hints_json` (transmitted hint texts); `glossary_code_points`; `hint_code_points`; insert-if-absent; never updated or deleted |
| `plan_item` | `(plan_id, position)` | unique `(plan_id, row_key)`; `snapshot_id`, `row_key` (composite FK to `source_rubric`); `unit_id` (FK); `effective_input_id` (FK); `route`; `label_state`; `memory_decision`; `memory_tier`; `memory_result_sha256`; `reuse_text` and `reuse_evidence_json` (only for `MEMORY`); `glossary_entries_json`; `hints_excluded`; `remote_translation`; `remote_verification`; `context_hash`; `round`; `credit` |

**Staging and publication.**
- Creation inserts a `STAGING` plan row, then items, units and effective inputs in batches of 5,000, each in its own short transaction, then flips the status to `PUBLISHED` in one short transaction.
- Readers filter to `PUBLISHED`.
- Recovery (D10 of M2) gains one step: it deletes the `plan_item` rows of `STAGING` plans in batches, then the plan rows, checking the status in each deleting transaction.
- Units and effective inputs are content-addressed immutable values and are never deleted. An orphan left by a killed creation is harmless and is reused by the next plan with the same value. This keeps recovery from ever touching a row that a published plan references.

**Stored report and live metadata.** The stored report is computed once at creation and never rewritten:
- `report_json` holds the canonical serialization of every report section (selection, routes, paths, first round, estimate, eligibility, notices). It contains no live or volatile value: no current time, no latest version, no workspace path.
- `plan show` renders the stored sections from `report_json` and the items from `plan_item`, and adds a separate `currentVersions` section (latest memory revision, latest glossary version, and whether each is newer than the pinned one). That section is read live, is never stored and is not part of the digest.

**Byte-identical guarantee.** For one plan, under the same application release:
- `plan show --plan <id> --jsonl` prints the same bytes on every invocation, whatever changes later in the workspace (imports, memory builds, rejections, policy and glossary changes, other plans, recovery).
- In `plan show --plan <id> --json`, the `plan` member is byte-identical in the same way; only the `currentVersions` member may change.
- In text output, every section except the final "Current versions" section is byte-identical.
- `plan preview --jsonl` with the same inputs prints the same bytes as `plan show --jsonl` of the plan created from them.

A release that changes how a stored report is rendered must introduce a new report format version and keep rendering `tp-report-v1` plans as before. The stored `report_json` is never migrated.

**Alternative:** recompute the items on `show` from the pinned versions. Rejected, because it is slower, and a stored plan must survive later snapshot or memory recovery bugs unchanged.

### D9 — CLI

`plan preview|create` take the options listed in the spec. `--chapter` and `--state` values are normalized (deduplicated and sorted) for the digest. `--budget` parses `^[A-Z]{3}:[0-9]+(\.[0-9]+)?$`.

**Text output** gives these sections:
- selection
- routes
- paths (stages with their basis)
- first round
- estimate (volumes, expected and conservative scenarios)
- eligibility
- notices
- current versions (`plan show` only)

**JSON output** uses the same sections with stable names. **JSONL output** prints the items only.

The commands are added to `CommandFactory`. Help text includes an example of a preview, a memory-only preview and a profile-based preview.

### D10 — Glossary preview

`GlossaryPreviewService` handles `--preview` on `approve` and `retire`. It reads everything inside one read transaction, so the snapshots, the latest glossary version `L` and the stored plans are one consistent view. It runs the same validation as the change, without the lock: language pair, duplicate active entry, unknown or retired entry and term words.

**Rows.** For approval it builds the hypothetical entry, and for retirement it loads the active entry. It evaluates `gloss-apply-v1` for that one entry over the rows of each published snapshot whose source language equals the entry's source language and whose dataset the entry allows, streaming with `SnapshotRowSource`. Plans and rows are always for target language `ru` in M3, so an entry for another target language affects nothing and the preview says so.

**Stored plans.** The preview considers only the change itself, version `L` to `L+1`, never the difference between a plan's pinned version and `L`:
- approve: an item of a published plan with the entry's language pair is affected when the entry applies to its row
- retire: an item is affected when its stored applicable entries list the entry. Plans pinned before the entry existed never list it and are not affected.

Each affected plan is reported with its ID, pinned glossary version, the number of affected items and `versionsBehind = L − pinned`. The preview states that stored plans never change, and that the change reaches a plan only through a new plan at a later version.

**Concurrency.** The preview reports the version `L` it read. If another approval or retirement commits after the preview, the real change may create a different version or be refused. The real change validates again under the lock, so a preview never authorizes it.

The preview never opens a write transaction. It needs V004 to read plans; on an unmigrated workspace it exits 3, like other readers.

### D11 — Tests and fixtures

- **Domain unit tests.**
  - filter intersection and union
  - native-ID ambiguity (duplicate rows, and integer vs text)
  - `term-match-v1` edges
  - `gloss-apply-v1` (dataset, chapter context, flat rows)
  - `tu-id-v1` golden value and verbatim sensitivity; `tp-input-v1` golden value and sensitivity to glossary and hints
  - `tm-hint-v1` ordering, the cap of 3 and rights exclusion
  - `tp-elig-v1` for every row of the D5 table
  - `PathGraph` exact missing counts, including paths with three and four gaps
  - credit examples from the specs, rounds with batch sizes 1 and 100, and comparator ties
  - a property test comparing incremental counts and credits with full recomputation after every round, on generated trees with deep chains and unscheduled ancestors
  - projection stages, memory-only equality of `AFTER_PLAN` and `AFTER_MEMORY`, and two gaps in one round
  - every estimate example in the specs: code points with supplementary characters, glossary and hint components, request splitting, oversized items, character and token pricing, the verification table above, repair counts, rounding up, `ZERO_NO_OPERATIONS`, unknown propagation, per-currency totals and budget results
  - strict profile parsing
- **Fixtures.**
  - Reuse `src/test/resources/memory/*` and the memory Synthesis fixture.
  - Add a small path-priority JSONL fixture `plan-tree.jsonl` covering: the PRD "existing localization" example (root, missing parent, labeled child), two gaps in one round, a chain with three gaps and a labeled leaf, a gap ancestor outside a subtree selection, duplicate native IDs, integer and text native IDs, a quarantined subtree and siblings sharing context.
  - Add a memory fixture with evidence from a second snapshot whose external processing is `DENIED` and cross-dataset reuse `PERMITTED`, for hint exclusion.
  - Add `src/test/resources/planning/profile-*.json` with fictitious prices.
- **SQLite tests.**
  - V004 on a fresh workspace and on an M2 workspace
  - staging invisibility
  - batches over 5,000 items (generated synthetic rows)
  - recovery of a staging plan by another mutating command, with published plans, units and effective inputs byte-identical
  - append-only behavior: later rejections, policy changes, glossary changes and imports leave the plan rows identical
- **CLI tests.**
  - every scenario in the specs
  - byte-identical repeated preview `--jsonl`, and preview `--jsonl` equal to `show --jsonl` after create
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
  - **Main-scope fill-missing preview with the example profile.** Assert items + excluded + preserved = selected rows of the main scope. Assert that the scheduled gaps equal the coverage gap count minus quarantined gaps, and that the `MEMORY` items equal the lookup's `REUSABLE` count at the same revision. Report the routes, units, distinct effective inputs, excluded hints, code points by component, requests, the first-round item count, code points and summed credit (printed next to the discovery figures 851 and 6,864, not asserted), the projection stages, the durations and the peak heap.
  - **Prefix evidence.** For the first 100, 1,000 and 5,000 `PROVIDER` items in plan order (rounds 1, 1–10 and 1–50 at the default batch size), report the cumulative projected complete paths (from the per-round projection), the translation volumes (items, distinct effective inputs, code points by component, requests) and the translation cost under the example profile. The test computes these with the domain estimator over the item prefix; there is no CLI option for it. Every printed amount is labeled `FICTITIOUS PROFILE PRICE`, and the output states that no actual provider price was used.
  - **Memory-only preview.** Assert that `AFTER_PLAN` equals `AFTER_MEMORY` and that every provider cost line is `ZERO_NO_OPERATIONS`.
  - **`plan create` and repeated `create`.** Assert `ALREADY_PLANNED`. Report the creation duration and the workspace size growth.
  - **Sleep preview by its chapter ID**, read from `source_chapter` by name in the test. Report it next to the discovery figures (587 gaps, 9,206 code points).
  - **Source integrity.** Assert that the input SHA-256 and the content digest are unchanged.

  The real snapshot is imported with its actual recorded rights, never with artificial `PERMITTED` rights; its estimates use the estimation hypothesis. It prints counts, amounts and timings only, never row content, and sets no performance thresholds.

## Risks / Trade-offs

- [Memory can fill only about 0.5 % of the Synthesis gaps, so plans look provider-heavy] → This is the honest consequence of the conservative M2 caps. M7 decides on relaxing them with evidence. The plan reports `SUGGESTION` and `HINT` counts so that the potential is visible.
- [Code points differ from the provider's billed characters (UTF-16 units, whitespace, context billing)] → This is stated in every estimate. `billedComponents` is explicit, and M4 verifies the counting rules and can add rule `estimate-v2`.
- [Token ratios and the output ratio for Russian are guesses] → They are explicit profile assumptions; a missing ratio makes the dependent lines unknown, never zero. M7 measures the actual usage.
- [Sampled verification volumes use the population mean] → Labeled as the expected scenario; the conservative scenario uses exact sums over every subject.
- [Request grouping differs from M5's real batching] → The requests are labeled as an estimate. Neither scenario is a billing bound, and the docs say so.
- [Transmitting hints is an M3 assumption; M4 may find that a provider cannot accept them] → Hints are a separate component with their own count, and a role prices them only through its components. A new `tm-hint` or `estimate` rule version can change this without touching stored plans.
- [The estimation hypothesis could be misread as permission] → The basis `TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED`, the `dispatchable` flag and the `PLANNING_TIME_ELIGIBILITY_ONLY` notice are printed together, and M5 must revalidate.
- [Pinning "latest" makes identical commands produce different plans over time] → This is intended. The digest exposes it, and `plan show` reports newer versions.
- [Plans accumulate: each real plan adds about 55k item rows] → This is acceptable (a few MiB per plan). Deletion is out of scope and listed as future work.
- [Orphan units and effective inputs after a killed creation] → They are harmless immutable rows, and later plans reuse them. They are documented.
- [Holding the lock while computing a full plan blocks other writers for tens of seconds on the real file] → Writers fail fast with exit 3. Preview takes no lock, and the duration is measured by the opt-in test.
- [Glossary preview scans every applicable snapshot] → It streams and is read-only; its duration on the real file is reported, not optimized.
- [Unscheduled gaps outside the selection keep blocking paths] → Projection reports this exactly. The filters are the user's choice.

## Migration Plan

V004 is applied by the next mutating command, `plan create` or any M1 or M2 mutation. Reading commands refuse a pending migration with exit code 3 and name a mutating command, as M1 specifies. This includes `plan preview`, `plan show`, `plan list` and glossary preview. Rollback means restoring the workspace file. V004 adds tables only, and source and memory tables are unchanged.

## Open Questions

- Whether M5 batches requests by priority round or by shared context may change `estimate-v1` grouping. This is deferrable: a new estimate rule version would not change the stored plans.
- Whether a provider accepts glossary entries and hints as separate request fields is an M4 finding. M3 counts them as transmitted input either way.
