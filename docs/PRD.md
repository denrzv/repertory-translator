# Product requirements — v0.1 (draft)

## Problem
The owner has multiple historical repertories in English and German and wants Russian localization without proofreading thousands of rubrics. A future repertory application consumes the exported localizations and is out of scope.

## Requirements

| ID | Requirement |
|---|---|
| FR-01 | Register datasets with stable ID, edition, language, checksum, format and rights status. |
| FR-02 | Import all rubric records and preserve identifiers, hierarchy, ordering and non-translatable metadata. |
| FR-03 | Dry-run inventory, character counts, cache hits, estimated cost and budget; no paid calls. |
| FR-04 | Translate entire datasets EN/DE → RU; optionally select rubric IDs, subtrees, terms or failed/stale records. |
| FR-05 | Supply ancestor context, glossary and disambiguation hints. |
| FR-06 | DeepL and OpenAI adapters behind a provider port; deterministic mock for offline tests. |
| FR-07 | Resume interrupted runs, enforce budget, timeout and retry limits. |
| FR-08 | Persistent, context-aware translation memory and versioned glossary. |
| FR-09 | Validate every record structurally; independently assess high-risk items and a sampled subset semantically. |
| FR-10 | No mandatory manual approval; export machine-translated records with explicit unresolved quality flags. |
| FR-11 | Optional bounded review; correct individual rubrics or terms and selectively retranslate. |
| FR-12 | Deterministic JSONL sidecars and machine-readable quality/usage summaries. |
| FR-13 | Repeatable provider benchmark and error analysis before choosing a default. |
| FR-14 | Native format round-trip adapters after actual formats are inspected (post-MVP if not needed). |

FR-01–13 are MVP scope; FR-14 is conditional.

## Non-functional requirements
Local-first, macOS Apple Silicon and Linux; secrets via environment variables, never Git/logs. Sources are read-only; outputs atomic and cannot overwrite inputs. Every expected rubric accounted for by candidate or explicit failure status. UTF-8; preserve original codepoints; use NFC for matching keys only. Stable order and provenance: source/context hash, provider/model, glossary/prompt version, run ID and usage. Bounded concurrency, transient-only retries with backoff and jitter; checkpoint results. Explicit configuration before external transmission; no patient data. Reserve conservative estimated costs before sending requests; stop when budget exhausted or usage cannot be reconciled. Provider-side limits recommended; exact hard billing guarantees are not assumed. Offline tests by default.

## Acceptance examples
```gherkin
Scenario: Full dataset translation
  Given a dataset with 6110 valid rubrics
  When I run translation with sufficient budget
  Then each rubric has a translation or explicit failure status
  And the original source checksum remains unchanged

Scenario: Resume
  Given 500 results were committed before interruption
  When I resume the same run
  Then completed current results are not dispatched again
  And ambiguous in-flight requests require reconciliation

Scenario: Targeted correction
  Given an approved terminology change
  When I preview and retranslate matching rubric IDs
  Then unrelated translations remain unchanged

Scenario: Limited review
  Given the manual review limit is 20
  When I generate the quality report
  Then the manual queue contains at most 20 items
  And all unresolved findings are counted
```

## Success targets (not measured)
100% source identity/hierarchy preservation and input coverage accounted for; no accepted structurally invalid records; resumable processing; default optional review cap of 20 per dataset. Semantic error rate remains unknown until evaluated. No claim of clinical validation.

## Non-goals
Medical advice, remedy recommendations, OCR, scraping restricted services, automatic public redistribution, GUI, multi-user hosting and exhaustive manual review.
