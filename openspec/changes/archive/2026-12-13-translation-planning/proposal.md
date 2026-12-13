# Proposal

## Why

Milestone M3 ([issue #9](https://github.com/denrzv/repertory-translator/issues/9), `docs/roadmap.md`) must turn imported snapshots and the M2 translation memory into a reproducible, offline work list with cost estimates before any provider adapter (M4) or execution (M5) exists. Today `coverage` counts gaps and `memory lookup` decides reuse per row, but nothing selects work, orders it by path gain, freezes the inputs it was computed from, or says what a run would cost.

The M2 opt-in run on the licensed local Synthesis snapshot fixes the planning baseline. The main scope has 179,041 rows, 123,723 supplied labels and 55,318 gaps (733,583 source code points). There are 97,989 complete paths. A memory lookup over all gaps gives `REUSABLE` 269, `SUGGESTION` 749, `CONFLICT` 914, `HINT` 23,606 and `NO_MATCH` 29,780. Memory under the conservative default caps can therefore fill about 0.5 % of the gaps. Almost all work goes to a provider, so path-gain ranking and honest cost estimates matter more than memory reuse. The snapshot's rights are `UNKNOWN`, so every real plan must stay local and is not dispatchable as it stands.

## What Changes

- **Plan selection.** `repertory plan preview` and `repertory plan create` select rows of one published snapshot. The selection intersects these filters:
  - the working scope (default; `--all-scopes` lifts it)
  - chapter (`--chapter`)
  - subtree (`--subtree`, `--subtree-id`)
  - row key or native ID (`--row`, `--id`)
  - term (`--term`, a case-insensitive word-sequence match)
  - label state (`--state missing|supplied`)
  - memory decision (`--memory-decision`)

  Values repeated within one filter are united. A native-ID selector that names more than one row is rejected with exit code 2, and so are an unknown selector and a named row outside the working scope.
- **Modes.** `fill-missing` is the default. It schedules only gaps and preserves every supplied label. `translate-all` also schedules rows with supplied labels and never changes them. `--memory-only` limits the plan to memory reuse: provider dispatch, remote verification and fallback are disabled, and unmatched work is listed explicitly. Quarantined and unresolved rows are never scheduled; they are counted with their reasons.
- **Routes from memory.** Each scheduled row gets one route: `MEMORY` (decision `REUSABLE` at the pinned memory revision), `PROVIDER`, or `UNMATCHED` (in memory-only plans). `SUGGESTION`, `HINT` and `CONFLICT` rows go to a provider; their decision and dependencies are recorded, never applied.
- **Path-gain priority.** Gaps are ranked deterministically by sole-gap credit in recomputed rounds. Credit is the number of paths for which the gap is the only missing node, computed from exact (never capped) missing counts. Ties break by ascending depth, numeric native ID and row key. The report shows the supplied labels it preserves, memory hits, gaps and three projection stages, also for remedy-linked paths: `CURRENT`, `AFTER_MEMORY` and `AFTER_PLAN`. `UNMATCHED` items are never assumed filled, so a memory-only plan's `AFTER_PLAN` equals its `AFTER_MEMORY`; any projection that fills them is a separately labeled hypothetical figure. Overlapping blocked paths are never summed.
- **Effective inputs.** A translation unit identifies what is translated: verbatim source, ancestor context, strategy and language pair. A separate effective-input identity adds what a provider would also receive: the applicable glossary entries and the memory hints that may be transmitted. Estimation and deduplication use the effective input. Neither identity is a request cache key, and M3 adds no cache.
- **Offline estimates.** The report gives the items, distinct units and effective inputs, the source, context, glossary and hint code points, and requests from explicit batching assumptions. It also gives tokens from explicit token, overhead and output-ratio assumptions, and verification and repair volumes and costs under the quality policy (2 % baseline, 20–200, high-risk items in addition, at most two repair attempts). The arithmetic for populations, rounding and zero populations is fixed by rule `estimate-v1`. The report gives an expected and a conservative scenario, and states that neither is a billing bound.
- **Pricing.** Prices come only from a local, strictly parsed estimate profile (`--profile`) with a dated price, a currency and a unit per role. No built-in prices exist. Any missing price or assumption makes the lines that need it `UNKNOWN`, with a reason, and never zero. An operation that provably needs no request is `ZERO_NO_OPERATIONS`. Currencies are never converted. An optional `--budget` is compared with both scenarios and reported only; it is not enforced.
- **Frozen, reproducible plans.** `plan create` stores an immutable plan. The plan pins the snapshot and its rights, mode, filters, memory revision, glossary version, profile digest and rule versions, and orders items bound to content-addressed translation units, effective inputs, eligibility values and context hashes. Identical inputs give the same plan digest; creating the plan again adds nothing. Preview writes nothing and prints the digest that `create` would store. `plan show` and `plan list` read stored plans. `plan show` keeps the stored report byte-identical and reports newer memory or glossary versions in a separate live section. Plans and items are never edited.
- **Dispatch eligibility recorded, not acted on.** Each item states whether it is eligible for local apply, remote translation and remote verification. The rights of every text that would be transmitted are checked against its own source: the target snapshot for the item's texts, each evidence entry for hint and reused forms. Cross-dataset reuse permission is not external-processing permission, and evidence that may not be transmitted is left out of the effective input without changing local evidence. Estimates assume the target snapshot's authorization and say so. Eligibility is planning-time only: a stored plan never authorizes dispatch, and M5 must revalidate the current rights and evidence first. M3 contacts no provider in any case.
- **Glossary preview.** `glossary approve --preview` and `glossary retire --preview` list the rows whose applicable approved entries would change, by snapshot and label state, and the stored plans with affected items, with each plan's pinned version. They evaluate only the change itself, read one consistent view and write nothing. A preview of an approval that would be refused exits as the approval would.
- **Storage.** Migration `V004__translation_planning.sql` adds the plan, item, unit and effective-input tables. Plan creation stages items in batches of at most 5,000 rows and publishes in one short transaction. Recovery also removes abandoned staging plans. Source and memory tables are untouched.
- **Tests and docs.** Offline tests use synthetic JSONL and Synthesis fixtures and a synthetic estimate profile whose prices are labeled fictitious. The opt-in real-snapshot check reconciles plan counts with coverage and memory lookup and reports the top-100 sole-gap figures against discovery. It also reports, for the first 100, 1,000 and 5,000 provider items, the cumulative projected path gains and the estimated translation volumes and costs, with every amount labeled as a fictitious profile price. This is test evidence, not a CLI feature, and it sets no performance thresholds. `README.md`, a new `docs/translation-planning.md`, `docs/database-schema.md` and `docs/roadmap.md` are updated.

### Scope and non-goals

In scope: the four M3 acceptance criteria of issue #9 and `docs/roadmap.md`.

Out of scope and deferred:
- provider adapters, current provider contracts and any network access (M4)
- runs, work items, attempts, budget reservation, candidates, active translations and the request cache (M5)
- `retranslate`, `repair-flagged` and `verify-existing` modes, and the `FAILED` and `STALE` candidate-state filters. They need candidates or findings, which arrive in M5 and M6.
- risk detection and actual sampling of verification items (M6). M3 estimates them from explicit shares only.
- the held-out control selection for the Sleep pilot (M7)
- built-in or fetched price lists, currency conversion and enforced budgets
- deleting or editing stored plans

No real dataset, extract, plan output, estimate profile with real negotiated prices, or generated translation is committed. CI never requires real data or network access.

### Assumptions

- **Change name.** The owner named this change `translation-planning`. The roadmap's suggested `plan-translation` is updated to match.
- **State filters** in M3 cover the label state and the memory decision. The candidate states arrive with candidates in M5.
- **Chapter selector** uses the row's native chapter ID (Synthesis `chapter_id`, JSONL `chapterId`). Free-text chapter names are not matched, so the selector cannot be ambiguous.
- **Code points approximate billed characters.** A provider may count characters differently. The plan states this, and M4 verifies each provider's counting rules.
- **Memory items are assumed filled** before provider items are ranked, because M5 applies them without a provider request.
- **Hints are assumed transmitted.** M3 assumes a provider request carries the applicable glossary entries and up to three permitted memory hint forms. M4 verifies what each provider accepts; a role prices these components only if its profile says so.
- **Estimates assume the target snapshot's authorization.** Otherwise every real plan would estimate nothing. The report states this basis next to the not-dispatchable flag.

## Capabilities

### New Capabilities

- `translation-planning`: row selection and filter intersection, ambiguous-selector rejection, modes and memory-only constraint, memory routing, transmitted hints, effective-input identity, exclusions, per-operation dispatch eligibility, immutable reproducible plans with pinned inputs, and the `plan preview|create|show|list` reports.
- `path-priority`: exact missing counts, sole-gap credit, deterministic round-based ranking, and current and projected label, full-path and remedy-linked path counts by stage.
- `cost-estimation`: the estimate profile format and its validation, code-point components, request and token estimates, the verification population and repair arithmetic, expected and conservative scenarios, zero and unknown cost lines, per-currency totals and budget comparison.

### Modified Capabilities

- `cli-contract`: the root help lists the `plan` group. Adds the plan command group and its JSON and JSONL output contract.
- `workspace-storage`: `plan create` joins the shared mutation lifecycle and the bounded short write transactions, and recovery removes abandoned staging plans.
- `glossary`: adds read-only previews of approvals and retirements against snapshots and stored plans.

## Impact

- **New code**:
  - `domain.planning`: selection, units, hints, effective inputs, eligibility, routes, credit and ranking, path projection
  - `domain.estimate`: profile, estimator, money
  - `application.planning` use cases and ports
  - SQLite plan repositories in `adapter.out.sqlite`
  - a profile reader in an outbound file adapter
  - `PlanCommand` in `adapter.in.cli`
  - a read-only glossary preview in `application.planning`, called by the existing glossary CLI commands
- **Schema**: migration `V004__translation_planning.sql`. Existing workspaces migrate on the next mutating command.
- **Dependencies**: none added.
- **Docs**: `README.md`, `docs/translation-planning.md` (new), `docs/database-schema.md`, `docs/roadmap.md` (change name), `docs/architecture.md` (CLI examples).
