# Proposal

## Why

Issue #27. The first live run on real data (Publicum Sleep, 1,588 rubrics, DeepL Free) succeeded technically, but each flat full path was sent without context, so DeepL read some paths as sentences:
- "Sleep, chill, during" became the imperative "Спи, расслабляйся, пока".
- 23 rows lost the chapter word.
- 77 rows (4.8%) lost or merged path segments. Another 46 rows gained commas, nearly all of them correct Russian grammar.
- 11 of 32 second-level headings were rendered inconsistently.

The existing advisory flags caught none of this. `docs/translation-strategies.md` already calls for benchmarking chapter context for flat paths, and the DeepL adapter already supports `context`, but only for tree labels. Spending more quota on unattended flat-path output first needs context and detection.

## What Changes

- **Opt-in DeepL setting `deepl.flatPathContext` (default `false`).** When it is `true`, flat-path items are grouped per chapter (the verbatim first top-level segment). Each request carries, as `context`, a fixed, versioned English description (`deepl-flat-context-v1`) that names the chapter. It is written as document content, because DeepL documents `context` as surrounding content, not instructions. Context is not billed. With the default, requests, payload digests and settings fingerprints stay exactly as they are today, so existing runs resume unchanged.
- **Two advisory flags for flat-path candidates, in `run quality` and the export `qualityFlags`:**
  - `SEGMENTS_MERGED`: the target has fewer top-level comma segments than the source; commas inside parentheses are ignored. Extra target commas are not flagged, because Russian grammar adds them before subordinate and participial clauses. On Sleep, 77 rows had fewer segments, all structural damage, while 46 had more, nearly all grammatical.
  - `INCONSISTENT_HEADING`: among a run's flat candidates sharing the same source first segment, or the same first two segments, this row's rendering of that heading differs from the run's majority rendering.

  They are advisory like the others. They never change quality states and never block export.
- **Out of scope:** per-segment translation, glossaries, automatic repair, OpenAI and any change to tree-label context. Any live comparison run is a separate owner-authorized step after merge.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `deepl-provider`: "Shared ancestor context" adds the opt-in flat-path chapter context.
- `localization-quality`: new requirements "Merged flat-path segments" and "Inconsistent flat-path headings".

## Impact

- **Code:**
  - DeepL settings parsing and canonical fingerprint, with the field omitted from the canonical form when `false`.
  - DeepL request grouping and body.
  - The two new `QualityFlag` values and a run-level heading check in `RunCandidateReview`.
  - No migration and no dependency.
- **Tests:** settings and fingerprint compatibility, WireMock request bodies and grouping, synthetic quality fixtures and the export and report codes.
- **Docs:** `docs/translation-providers.md` (setting and rule), `docs/execution.md` (flags), `docs/translation-strategies.md`.
- Refs #27.
