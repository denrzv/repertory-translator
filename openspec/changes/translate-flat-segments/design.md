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
2. **Unit shape: a tree label.** A segment is a label translated with its ancestor context, which is exactly the existing `TREE_LABEL` meaning. The unit is therefore `TREE_LABEL`: its text is the verbatim substring after the parent's path and its separator (keeping the source's own spacing), and its single ancestor is the parent's verbatim path. Roots have no ancestor.
   - Equal text and context yield the same content-addressed unit as any identical tree-label request, which is correct, because it is the same translation request.
   - Segment rows are recognised by their `FLAT` path kind together with a `flatParentRowKey` field in the item record, never by a strategy value.
   - Rejected during implementation: a new `FLAT_SEGMENT` strategy. V004's `CHECK` on `translation_unit.strategy` and its context rule would have needed a table-rebuild migration. The interim workaround, storing `TREE_LABEL` in the column while the unit identity says otherwise, would have recorded misleading data.
3. **Definition and rules.**
   - `--flat-strategy` enters the plan definition only when it is `segments`, so default definitions, digests and reports stay byte-identical. A golden test pins this.
   - A new rule version `tp-flat-seg-v1` is pinned only for `segments` plans.
   - The item record gains `flatParentRowKey` (string or null) only for segment-strategy items, and the frozen execution context carries it.
4. **DeepL.** There is no code change: `TREE_LABEL` items already send their ancestors as `context` and are grouped by context, so siblings share a request and the context is the parent path. `flatPathContext` checks only `FLAT_PATH`. With `segments`, Sleep becomes roughly one request per distinct parent path: a few hundred small sequential requests with no retries.
5. **Assembly in review.**
   - `targetPath` is computed once per review. Successful segment-strategy candidates are indexed by row key, then each row's parent chain is resolved through `flatParentRowKey`, with memoization so the work is linear.
   - A row without a parent uses its own text. A row whose parent has no successful candidate, or whose parent's `targetPath` is null, gets `targetPath` null and `PATH_INCOMPLETE`.
   - Candidates stay immutable: `targetText` remains the provider's text for the unit, and `targetPath` is derived output.
   - Export writes `targetPath` right after `targetText`, and `null` for every other unit. The SQLite export proposal (#26) will carry it as a column.
6. **Memory.** For a segment row with a derived parent, memory results describe the whole path, not the unit text. Codex review found that reusing them would assemble paths such as `Сон, Сон, глубокий`. Such rows therefore never route to `MEMORY` and never transmit hints. The decision stays in reports, and roots keep normal routing. Unit-level memory matching is deferred, because OOREP has no supplied labels. For the same reason, glossary entries for segment rows are matched on the unit text, not the whole path. Otherwise an approved term in a parent heading would attach to every child request, and with external DeepL glossaries disabled that would refuse the whole subtree.
7. **Flags.** `PATH_INCOMPLETE` is inserted alphabetically into `QualityFlag`. `SEGMENTS_MERGED` uses each candidate's own source and target texts, for `FLAT_PATH` and for segment-strategy rows, but not for tree labels of explicit trees. `INCONSISTENT_HEADING` stays limited to `FLAT_PATH`.

8. **Pacing.** This decision was added after the live run.
   - `DispatchSettings` gains `minIntervalMillis` (0–60000). It enters the canonical fields only when it is positive, as `flatPathContext` does.
   - The run loop records the instant the last external transmission completed and, before acquiring the next permit, waits through an injected clock and sleeper. Measuring from completion rather than from the dispatch call keeps spacing correct even when send-time revalidation is slow. Codex review found that measuring from the dispatch call did not. Tests therefore never sleep, and no transaction is open while waiting.
   - Mock, memory and blocked items are not paced.
   - Alternative rejected: honoring `Retry-After` with automatic retries. That would resend refused, unknown-cost requests, which project rules forbid without owner action. Pacing prevents the refusal instead.

## Risks / Trade-offs

- [Very short fragments such as "during" or "that he was" may translate poorly] → The parent path is always sent as context, and the planned Sleep rerun measures this against runs 1 and 2 before any bulk use.
- [Many small requests risk rate limiting (`429`), which is not retried] → This was confirmed live: 222 of 296 Sleep requests were refused. Decision 8 adds opt-in pacing, and refused rows stay failed and visibly incomplete.
- [A parent filtered out of the selection leaves descendants with `PATH_INCOMPLETE`] → It is reported, not hidden. Chapter selections include their parents, because prefixes share the chapter's first segment.
- [Duplicate paths (one pair in Publicum)] → The lowest source position is chosen deterministically as the parent.
- [Multi-segment remainders (25% of Sleep, 29% of Publicum) can still be merged inside one text] → They are reported by `SEGMENTS_MERGED`, and the Sleep rerun counts them separately.
  - Alternative deferred: translation-only nodes. These would be plan entries for missing in-between paths, with their own work items and candidates. That needs a migration and changes to run accounting and export, and it is justified only if the measured merge rate in that subset is material.
