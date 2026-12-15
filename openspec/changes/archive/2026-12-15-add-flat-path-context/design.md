# Design

## Context

- **Request building.** `RequestBuilder` (application) groups DeepL items by language pair, verbatim unit context, strategy and glossary set. `DeepLProvider.body` sends `context` only for `TREE_LABEL` units, joined by `\n` (`deepl-context-v1`), with `split_sentences "0"`. Flat-path units have no context (`tu-id-v1`), so each Publicum path reaches DeepL as a lone string. The adapter's rule list (`deepl-translate-v1`, `deepl-context-v1`, the glossary rule) feeds `SettingsFingerprint`.
- **Persistence.** Runs persist canonical effective settings and verify them, together with the fingerprint and the payload digests, on resume ("Reproducible effective settings").
- **Quality review.** `RunCandidateReview` already holds every successful candidate and its unit in memory, computes per-candidate `QualityFlag`s, and feeds both `run quality` and the export.

## Goals / Non-Goals

**Goals:**
- Give DeepL a domain and chapter frame for flat paths.
- Make structural damage visible.
- Keep every stored run reproducible.

**Non-Goals:**
- No new translation unit or plan identity: plans and units are unchanged.
- No per-segment strategy, no glossary and no default change for existing settings files.

## Decisions

1. **The setting `deepl.flatPathContext` (boolean, default `false`) lives in the existing settings format version 1.**
   - When it is `false`, the canonical settings omit it and the rule list stays exactly `deepl-translate-v1`, `deepl-context-v1` and the glossary rule. Fingerprints, payload digests and resume of stored runs therefore stay byte-identical, which a golden test pins.
   - When it is `true`, the canonical settings include it and the rule list adds `deepl-flat-context-v1`, so the fingerprint changes.
   - Alternatives rejected:
     - Turning it on by default: that changes stored fingerprints.
     - A new settings format version: that adds churn for one boolean.
     - Putting the context into units at planning time: that changes unit and plan identity and couples a DeepL-specific framing to the planner.
2. **Chapter segment.** A shared domain helper splits a text into top-level segments at commas outside parentheses, trimming surrounding spaces. The chapter is the first segment of the item's verbatim source text. The draft key gains `\u0000chapter:<segment>` only when the setting is `true` and the strategy is `FLAT_PATH`. Items with different chapters never share a request.
3. **Context text for `deepl-flat-context-v1`.** The context reads as document content, never as instructions. DeepL documents `context` as surrounding content "like showing a human translator the paragraphs before and after" and warns that system-prompt-style instructions "do not work reliably". The text is exactly `Homeopathic repertory of symptoms, chapter "<segment>". The entries are rubric headings listing a symptom and its details.` Changing the wording requires a new rule version. DeepL does not bill context, and the M7 usage report confirmed this.
   - Alternative for later: DeepL's `custom_instructions`, a dedicated instruction channel. Its Russian and Free-plan support is unverified, so it is deferred until context alone is measured.
4. **Structural flags.** `QualityFlag` gains `INCONSISTENT_HEADING` and `SEGMENTS_MERGED`, placed in alphabetical order so exported arrays stay sorted.
   - **`SEGMENTS_MERGED`** is per candidate: the target has fewer top-level segments than the source. Only a loss is flagged, because extra Russian commas before subordinate and participial clauses are grammatical. A conjunction word list was rejected: on the Sleep run it hid real segments, since rubric fragments such as "during" and "when" translate to conjunctions themselves.
   - **`INCONSISTENT_HEADING`** is computed once per review over the run's `FLAT_PATH` candidates. For levels k = 1 and 2, candidates are grouped by their first k source segments. Each candidate's k-th target segment counts as a rendering if it exists. A group with at least two renderings gets a majority rendering (highest count, then the lexicographically smallest). Every candidate whose rendering differs from the majority is flagged.
   - The check uses linear passes with hash maps, so for about 75k rows it adds no hot-path cost.
   - Tree-label candidates are exempt, because their targets are single labels.
5. **Reporting.** The report's counts by code and the export's `qualityFlags` enumerate the enum, so both new codes appear without format changes. They remain advisory: candidate quality, selections and export eligibility do not change.

## Risks / Trade-offs

- [DeepL may still ignore the context] → That's measured, not assumed. A supervised rerun of Sleep with the setting on compares the new flags with run 1 before any bulk use.
- [A majority rendering can itself be wrong] → The flag marks inconsistency, not correctness, and the docs say so.
- [The chapter becomes the first segment, even for odd paths] → It is verbatim source text, used only as context. Identity is unaffected.
