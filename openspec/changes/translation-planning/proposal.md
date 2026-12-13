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
- **Path-gain priority.** Gaps are ranked deterministically by sole-gap credit in recomputed rounds. Credit is the number of paths for which the gap is the only missing node. Ties break by ascending depth, numeric native ID and row key. The report shows the supplied labels it preserves, memory hits, gaps, complete paths now and the projected complete paths after the memory items and after the whole plan, also for remedy-linked paths. Overlapping blocked paths are never summed.
- **Offline estimates.** The report gives the items, distinct translation units, source and context code points, and requests from explicit batching assumptions. It also gives token counts from explicit token assumptions, and the expected and upper-bound verification and repair cost under the quality policy (at most two repair attempts).
- **Pricing.** Prices come only from a local, strictly parsed estimate profile (`--profile`) with a dated price, a currency and a unit per role. No built-in prices exist. Any missing price or assumption makes that component `UNKNOWN`, with a reason, and never zero. Currencies are never converted. An optional `--budget` is compared with the estimate and reported only; it is not enforced.
- **Frozen, reproducible plans.** `plan create` stores an immutable plan. The plan pins the snapshot, mode, filters, memory revision, glossary version, profile digest and rule versions, and orders items bound to content-addressed translation units and context hashes. Identical inputs give the same plan digest; creating the plan again adds nothing. Preview writes nothing and prints the digest that `create` would store. `plan show` and `plan list` read stored plans and report whether newer memory or glossary versions exist. Plans and items are never edited.
- **Dispatch eligibility recorded, not acted on.** A plan states the snapshot's external-processing right. A plan whose snapshot does not permit external processing is marked not dispatchable for `PROVIDER` items. M3 contacts no provider in any case.
- **Glossary preview.** `glossary approve --preview` and `glossary retire --preview` list the rows whose applicable approved entries would change, by snapshot and label state, and the stored plans with affected items. They write nothing. A preview of an approval that would be refused exits as the approval would.
- **Storage.** Migration `V004__translation_planning.sql` adds the plan, item and unit tables. Plan creation stages items in batches of at most 5,000 rows and publishes in one short transaction. Recovery also removes abandoned staging plans. Source and memory tables are untouched.
- **Tests and docs.** Offline tests use synthetic JSONL and Synthesis fixtures and a synthetic estimate profile whose prices are labeled fictitious. The opt-in real-snapshot check reconciles plan counts with coverage and memory lookup and reports the top-100 sole-gap figures against discovery, without performance thresholds. `README.md`, a new `docs/translation-planning.md`, `docs/database-schema.md` and `docs/roadmap.md` are updated.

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

## Capabilities

### New Capabilities

- `translation-planning`: row selection and filter intersection, ambiguous-selector rejection, modes and memory-only constraint, memory routing, exclusions, dispatch eligibility, immutable reproducible plans with pinned inputs, and the `plan preview|create|show|list` reports.
- `path-priority`: sole-gap credit, deterministic round-based ranking, and current and projected label, full-path and remedy-linked path counts.
- `cost-estimation`: the estimate profile format and its validation, code point, context, unit, request and token estimates, expected and upper-bound verification and repair cost, unknown-cost reporting, per-currency totals and budget comparison.

### Modified Capabilities

- `cli-contract`: the root help lists the `plan` group. Adds the plan command group and its JSON and JSONL output contract.
- `workspace-storage`: `plan create` joins the shared mutation lifecycle and the bounded short write transactions, and recovery removes abandoned staging plans.
- `glossary`: adds read-only previews of approvals and retirements against snapshots and stored plans.

## Impact

- **New code**:
  - `domain.planning`: selection, units, routes, credit and ranking, path projection
  - `domain.estimate`: profile, estimator, money
  - `application.planning` use cases and ports
  - SQLite plan repositories in `adapter.out.sqlite`
  - a profile reader in an outbound file adapter
  - `PlanCommand` in `adapter.in.cli`
  - a read-only glossary preview in `application.planning`, called by the existing glossary CLI commands
- **Schema**: migration `V004__translation_planning.sql`. Existing workspaces migrate on the next mutating command.
- **Dependencies**: none added.
- **Docs**: `README.md`, `docs/translation-planning.md` (new), `docs/database-schema.md`, `docs/roadmap.md` (change name), `docs/architecture.md` (CLI examples).
