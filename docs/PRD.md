# Product requirements — DeepL-first MVP

## Problem
The owner has multiple historical repertories in English and German and wants Russian localization without proofreading thousands of rubrics. A future repertory application consumes the exported localizations and is out of scope.

## MVP delivery policy
DeepL is the sole real translation provider for MVP. Mock remains for offline tests; the delivered OpenAI adapter remains dormant and requires no further integration, credentials or live acceptance. First deliver M5 Lite, then evaluate DeepL in M7 Pilot, implement essential checks in M6 Lite, and version the JSONL localization output in M8; the SQLite sidecar is deferred until a consumer requires it. M9 and deferred enhancements require a concrete need and owner approval. Retain delivered M0–M4 behavior and mandatory safety invariants.

## Requirements

| ID | Requirement |
|---|---|
| FR-01 | Register datasets with stable ID, edition, language, checksum, format and rights status. |
| FR-02 | Import all rubric records and preserve identifiers, hierarchy, ordering and non-translatable metadata. |
| FR-03 | Dry-run inventory, character counts, cache hits, estimated cost and budget; no paid calls. |
| FR-04 | Translate entire datasets EN/DE → RU; optionally select rubric IDs, subtrees, terms or failed/stale records. |
| FR-05 | Supply ancestor context and retain local glossary and hint evidence. Respect provider capability omissions; explicitly disable external DeepL glossaries in MVP. |
| FR-06 | Use DeepL for MVP translation; deterministic mock for offline tests. Retain the delivered OpenAI adapter without new work or live use. |
| FR-07 | Resume interrupted sequential runs, enforce budget and timeouts; no automatic retries in MVP. Reconcile ambiguous attempts without blind resends. |
| FR-08 | Persistent, context-aware translation memory and versioned glossary. |
| FR-09 | Validate every record structurally and flag detectable risks; use a small optional expert sample to assess semantics. No mandatory external semantic verifier. |
| FR-10 | No mandatory manual approval; export machine-translated records with explicit unresolved quality flags. |
| FR-11 | Optional bounded review; retain findings. Advanced correction, rollback and selective retranslation workflows are deferred. |
| FR-12 | Deterministic, versioned local JSONL and basic quality/usage reporting. An SQLite sidecar is deferred until a concrete consumer requires it (ADR-002). |
| FR-13 | Small DeepL quality pilot and error analysis before bulk translation. No mandatory provider comparison or benchmark engine. |
| FR-14 | Native format round-trip adapters after actual formats are inspected (post-MVP if not needed). |

FR-01 through FR-13 describe the reduced rollout above; FR-14 is conditional. M5 Lite delivers the first runnable local pipeline. M7 Pilot and M6 Lite establish evidence before bulk translation. M8 is conditional; M9 is post-MVP. See [delivery criteria](roadmap.md).

| ID | Additional requirement | Priority |
|---|---|---|
| FR-15 | Preserve supplied labels, comments and source tags. | Must |
| FR-16 | Seed local translation memory from authorized existing translations. | Must |
| FR-17 | Fill only missing labels by default for Synthesis. | Must |
| FR-18 | Distinguish explicit trees from flat source paths. | Must |
| FR-19 | Resolve memory matches using source, context and permission scope. | Must |
| FR-20 | Extract glossary candidates with frequencies and evidence. | Must |
| FR-21 | Prioritize gains in complete localized paths. | Should |
| FR-22 | Audit supplied translations without automatic replacement. | Deferred |
| FR-23 | Suggest cross-source alignments. | Later |
| FR-24 | Detect source conflicts separately from translation errors. | Later |
| FR-25 | Track origin, match method, dependencies and independent quality state. | Must |
| FR-26 | Report label coverage and full paths separately. | Must |
| FR-27 | Import and export a versioned portable memory under source permissions. | Should |
| FR-28 | Preview and selectively retranslate dependencies of a changed term. | Deferred (retain delivered preview) |

## Non-functional requirements
Local-first, macOS Apple Silicon and Linux; secrets via environment variables, never Git/logs. Sources are read-only; outputs atomic and cannot overwrite inputs. Every expected rubric accounted for by candidate or explicit failure status. UTF-8; preserve original codepoints; use NFC for matching keys only. Stable order and provenance: source/context hash, provider/model, glossary/prompt version, run ID and usage. Sequential processing with durable checkpoints; no automatic retries in MVP. Concurrency, backoff and jitter are deferred. Explicit configuration before external transmission; no patient data. Reserve conservative estimated costs before sending requests; stop when budget exhausted or usage cannot be reconciled. Provider-side limits recommended; exact hard billing guarantees are not assumed. Offline tests by default.

## Acceptance examples
```gherkin
Scenario: Existing localization
  Given a translated root, a missing parent and a translated child
  When I plan to fill missing labels
  Then only the parent is scheduled
  And filling it would complete two paths
  And supplied labels remain unchanged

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

Scenario: Targeted correction (deferred)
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
