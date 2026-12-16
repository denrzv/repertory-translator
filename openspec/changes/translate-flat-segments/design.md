# Design

## Context

- **Planning.** `ItemBinder` creates `TREE_LABEL` units for `RESOLVED` rows (ancestor texts from `rubric_path`) and `FLAT_PATH` units for `FLAT` rows. `RequestBuilder` groups DeepL items by language pair, verbatim context, strategy and glossary. `DeepLProvider.body` sends context only for `TREE_LABEL`.
- **Plan items.** Each item persists `item_json`, exactly as `plan show --jsonl` prints it, so new fields need no migration.
- **Review and export.** `RunCandidateReview` holds every successful candidate of a run with its unit and live plan item, computes flags, and feeds `run quality` and `run export`.
- **Shared helper.** `TopLevelSegments` (from the flat-path context change) splits paths at commas outside parentheses.

## Goals / Non-Goals

**Goals:**
- Repertory-faithful Russian paths for OOREP, consistent headings by construction, and fewer billed characters.
- Reuse the tree-label machinery.

**Non-Goals:**
- No change to source rows, row keys, coverage, plan defaults, existing plans or runs.
- No automatic inclusion of ancestors outside the selection.
- No cross-run assembly.

## Decisions

1. **Derivation lives in planning, not import.**
   - Discovery says OOREP prefixes are derived navigation only, so the snapshot stays flat.
   - The planner builds a prefix index once per plan: a map from a row's top-level segment list to the lowest source position.
   - For each scheduled `FLAT` row it tries prefixes from longest to shortest. This is linear in the number of segments.
   - Alternative rejected: a new import adapter version with stored parents. That changes source identity and content digests, and would present inferred structure as source data.
2. **Unit shape.** `FLAT_SEGMENT` text is the verbatim substring after the parent's path and its separator, preserving the source's own spacing. Its ancestor list is the single verbatim parent path. `tu-id-v1` covers the strategy, so units never collide with `FLAT_PATH` or `TREE_LABEL`.
   - Alternative rejected: using the parent's own segment chain as ancestors. A full parent path reads as natural document content, and DeepL documents `context` as that kind of text.
3. **Definition and rules.**
   - `--flat-strategy` enters the plan definition only when it is `segments`, so default definitions, digests and reports stay byte-identical. A golden test pins this.
   - A new rule version `tp-flat-seg-v1` is pinned only for `segments` plans.
   - The item record gains `flatParentRowKey` (string or null) only for `FLAT_SEGMENT` items.
4. **DeepL.** `body` sends `context` when the head item is `TREE_LABEL` or `FLAT_SEGMENT` and its context is non-empty, using the existing `\n` separator. A `FLAT_SEGMENT` item has only one ancestor, so the context is the parent path. The existing grouping key already separates by context and strategy, so siblings share a request. `flatPathContext` checks only `FLAT_PATH`. With `segments`, Sleep becomes roughly one request per distinct parent path: a few hundred small sequential requests with no retries.
5. **Assembly in review.**
   - `targetPath` is computed once per review. Successful `FLAT_SEGMENT` candidates are indexed by row key, then each row's parent chain is resolved through `flatParentRowKey`, with memoization so the work is linear.
   - A row without a parent uses its own text. A row whose parent has no successful candidate, or whose parent's `targetPath` is null, gets `targetPath` null and `PATH_INCOMPLETE`.
   - Candidates stay immutable: `targetText` remains the provider's text for the unit, and `targetPath` is derived output.
   - Export writes `targetPath` right after `targetText`, and `null` for every other unit. The SQLite export proposal (#26) will carry it as a column.
6. **Flags.** `PATH_INCOMPLETE` is inserted alphabetically into `QualityFlag`. `SEGMENTS_MERGED` uses the candidate's own source and target texts for both flat strategies. `INCONSISTENT_HEADING` stays limited to `FLAT_PATH`, since segment translation makes it impossible by construction.

## Risks / Trade-offs

- [Very short fragments such as "during" or "that he was" may translate poorly] → The parent path is always sent as context, and the planned Sleep rerun measures this against runs 1 and 2 before any bulk use.
- [Many small requests risk rate limiting (`429`), which is not retried] → A failed request leaves its rows failed and visibly incomplete, and the owner can resume or rerun. Sleep is small enough to observe this.
- [A parent filtered out of the selection leaves descendants with `PATH_INCOMPLETE`] → It is reported, not hidden. Chapter selections include their parents, because prefixes share the chapter's first segment.
- [Duplicate paths (one pair in Publicum)] → The lowest source position is chosen deterministically as the parent.
- [Multi-segment remainders (25% of Sleep, 29% of Publicum) can still be merged inside one text] → They are reported by `SEGMENTS_MERGED`, and the Sleep rerun counts them separately.
  - Alternative deferred: translation-only nodes. These would be plan entries for missing in-between paths, with their own work items and candidates. That needs a migration and changes to run accounting and export, and it is justified only if the measured merge rate in that subset is material.
