# Proposal

## Why

Issue #31. Two supervised DeepL runs on Publicum Sleep showed that sending whole comma paths cannot give repertory-quality output.
- **Without context:** DeepL misread paths as sentences: 8 imperatives, and "chill" read as "relax".
- **With chapter context:** it fixed those misreadings, but rewrote paths into fluent prose. Merged segments went from 77 to 121, and 11 of 32 headings stayed inconsistent.

The owner chose to translate each path node once, with its parent path as context, and assemble the Russian path. This guarantees structure and consistent headings. It also cuts billed characters for Sleep from about 52k to about 15k, and for all of Publicum from 2.96M to about 0.7M.

## What Changes

- **New plan option `--flat-strategy path|segments`** (default `path`, so existing plans and digests are unchanged). With `segments`, each flat-path row gets:
  - a **derived parent**: the longest proper top-level prefix of its path that is itself a row of the snapshot;
  - a `TREE_LABEL` **unit** (a label translated with its ancestor context, exactly what a segment is) whose text is the remaining segment(s) and whose only ancestor is the parent's verbatim path. No new strategy value and no migration are needed;
  - the **derived parent row key**, recorded in the plan item.

  Rows without such a prefix keep their whole path as their text. The derivation is for translation only: source rows, row keys, native IDs and coverage are unchanged.
- **Known limitation, by owner decision (option A).** Some rows have no rubric for their in-between path: 25% of Sleep and 29% of Publicum.
  - Their text is the multi-segment remainder, usually two segments, such as `banquet, of being at a`, sent as one text. DeepL can still merge segments inside it, and `SEGMENTS_MERGED` reports this.
  - Shared headings stay consistent, because every heading shared by several rubrics exists as a rubric. In Sleep, the 447 missing in-between paths serve 404 rows.
  - Translation-only nodes for those paths would need plan entries that are not source rows, together with a migration and accounting changes. They are deferred until the Sleep measurement shows they are needed.
- **Memory:** segment rows that have a parent never reuse or hint whole-path memory, because that evidence translates the whole path, not the segment. They route to the provider, or to `UNMATCHED` in a memory-only plan. This was found by Codex review.
- **DeepL:** as tree-label items, segment items share a request with their siblings and carry the parent path as `context`. `flatPathContext` does not apply to them.
- **Review and export:** each segment-strategy row (its plan item records `flatParentRowKey`) gains `targetPath`. It is the assembled Russian path, built from the same run's successful candidates of its ancestors and itself and joined with `, `.
  - When an ancestor has no successful candidate, `targetPath` is null and the row carries the advisory flag `PATH_INCOMPLETE`.
  - Other rows have a null `targetPath`.
  - The format stays `repertory-run-export-v1`, because the field is added.
- **Request pacing:** an optional `dispatch.minIntervalMillis` setting, default 0, which leaves fingerprints unchanged. With it, runs wait between external transmissions.
  - It was added after the first live segment run on Sleep. DeepL Free returned `429` for 222 of 296 requests after 74 had succeeded within about 50 seconds.
  - A failed item is terminal, and `targetPath` assembles only within one run, so a chapter cannot be completed without pacing.
  - There is no retry.
- **Out of scope:**
  - changes to import adapters or stored source rows;
  - automatically adding missing ancestors to a plan;
  - glossaries and automatic repair;
  - any change for explicit trees.
  - A live comparison run is a separate owner-authorized step after merge.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `translation-planning`: "Translation units and context hashes" maps segment-strategy flat rows to `TREE_LABEL`, and a new requirement "Segment strategy for flat paths" is added.
- `deepl-provider`: new requirement "Segment units carry their parent path".
- `cli-contract`: new requirement "Assembled segment paths in export".
- `localization-quality`: new requirement "Incomplete assembled paths".
- `run-execution`: new requirement "Optional request pacing".

## Impact

- **Code:** plan option, definition and item record (`item_json`, no migration), `ItemBinder` and the snapshot model (prefix index), review assembly and the export field, and the new flag. No new `Strategy` value, and no change to the stored unit schema.
- **Tests:** synthetic fixtures for derivation, units, grouping, assembly, the incomplete flag and digest compatibility.
- **Docs:** `docs/translation-strategies.md`, `docs/translation-planning.md` and `docs/execution.md`.
- Refs #31.
