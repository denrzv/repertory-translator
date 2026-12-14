# Delivery roadmap

Use milestone order. Each issue describes a delivery outcome. Split large issues into smaller reviewed OpenSpec changes when needed. Source discovery is complete for the inspected snapshots.

| Stage | Issue | Suggested first change |
|---|---|---|
| M0 | [#1 Bootstrap Java 25 CLI and CI](https://github.com/denrzv/repertory-translator/issues/1) | `bootstrap-java-cli` |
| M1 | [#2 Import Synthesis and synthetic JSONL offline](https://github.com/denrzv/repertory-translator/issues/2) | `import-synthesis` |
| M2 | [#8 Build contextual translation memory and glossary](https://github.com/denrzv/repertory-translator/issues/8) | `translation-memory` |
| M3 | [#9 Plan translation and estimate costs offline](https://github.com/denrzv/repertory-translator/issues/9) | `translation-planning` |
| M4 | [#3 Implement mock, DeepL and OpenAI provider adapters](https://github.com/denrzv/repertory-translator/issues/3) | `add-translation-providers` |
| M5 | [#4 Implement resumable execution and budget accounting](https://github.com/denrzv/repertory-translator/issues/4) | `execute-translation-runs` |
| M6 | [#5 Check translations and audit existing Russian labels](https://github.com/denrzv/repertory-translator/issues/5) | `check-localization-quality` |
| M7 | [#6 Benchmark providers and pilot Synthesis Sleep](https://github.com/denrzv/repertory-translator/issues/6) | `benchmark-synthesis-sleep` |
| M8 | [#7 Export JSONL and SQLite localization sidecars](https://github.com/denrzv/repertory-translator/issues/7) | `export-localizations` |
| M9 | [#10 Add OOREP SQLite adapter for Publicum and Kent DE](https://github.com/denrzv/repertory-translator/issues/10) | `import-oorep` |

## Acceptance by stage

### M0 — Bootstrap Java 25 CLI and CI

Provide a runnable offline skeleton and build checks.

- Commit Maven Wrapper and pin versions compatible with JDK 25 and macOS Apple Silicon.
- Picocli --help exits 0. Unknown arguments return a nonzero exit code and diagnostics on stderr. No dataset, credentials or provider requests are needed.
- Use one module and test dependency direction with ArchUnit. Include JUnit 5, AssertJ, a localhost WireMock smoke test and logging without secrets.
- Run ./mvnw verify on Java 25 in GitHub Actions and locally. Document commands, results and any untested platforms.
- Exclude source adapters, migrations, translation, paid calls, Spring and servers.

### M1 — Import Synthesis and synthetic JSONL offline

Discovery is complete. Use docs/discovery/synthesis.md and synthetic fixtures.

- Register immutable checksummed snapshots, metadata and separate permissions. Version SQLite migrations.
- Support explicit trees and flat input in synthetic JSONL. Validate keys, cycles, parent scope, encoding and levels.
- Read Synthesis base tables read-only. Retain supplied RU, provenance, references, grades 1–4, authors and flags. Handle duplicate native IDs and ambiguous links without losing rows.
- Report label and full-path coverage separately. Default to chapters 2–42. Preserve Old Symptoms and Personal separately.
- Check stable counts and hashes on fixtures. Optional local snapshot expectations are in discovery. Never require real data in CI.

### M2 — Build contextual translation memory and glossary

Seed reusable memory from supplied localizations within permitted scopes.

- Track origin, evidence, match type, quality and dependencies separately. Exclude flagged or rejected evidence from automatic reuse.
- Distinguish exact path, chapter and parent, parent-only and label matches. Test disagreement, context and cross-source restrictions.
- Generate reviewable glossary candidates with frequencies. Keep them separate from approved terms and request cache.
- Support versioned local memory export and import with permission checks, provenance and idempotent round trips.

### M3 — Plan translation and estimate costs offline

Generate a reproducible work list without calling providers.

- Intersect source, chapter, subtree, ID, term and state filters. Reject ambiguous ID selectors.
- Default to filling missing Synthesis labels. Show preserved labels, memory hits, gaps, full paths and projected path gains. Rank sole gaps deterministically.
- Estimate code points, context, requests, token assumptions and bounded verification and repair cost using explicit pricing. Report unknown costs.
- Preview glossary changes and memory-only runs without network access or modifications to source data.

### M4 — Implement mock, DeepL and OpenAI provider adapters

Use a common provider port and test adapters offline.

- Mock is deterministic. Verify current provider contracts and pin settings in run metadata.
- DeepL batches share context and map by recorded order. Validate response cardinality. OpenAI returns structured results with exact unique keys.
- Use WireMock for timeouts, rate limits, malformed output and injection-like data. Redact secrets and payloads.
- Block live dispatch until rights, explicit opt-in and budget reservation are satisfied.

Status: complete. Specified in `openspec/specs/` (`translation-providers`, `dispatch-authorization`, `deepl-provider`, `openai-provider`, `cli-contract`); change archived at [`2026-12-14-add-translation-providers`](../openspec/changes/archive/2026-12-14-add-translation-providers). Contracts, gate and transport rules: [translation-providers.md](translation-providers.md).

### M5 — Implement resumable execution and budget accounting

Execute plans with bounded concurrency, durable checkpoints and targeted retranslation.

- Persist candidates, evidence, selection history and usage atomically in short transactions outside HTTP calls.
- Reserve before dispatch and reconcile usage. Recover ambiguous attempts without blind retries. Test crashes on both sides of persistence.
- Resume skips valid completed work and isolates stale work. Support targeted correction and rollback without overwriting imported labels.
- Enforce retry limits and memory-only isolation, including verification and fallback.
- Technical backlog from the M4 review: the M4 gate rebuilds the full request set and re-evaluates all memory hints for every authorization, which may be quadratic at real Synthesis scale. Use an immutable execution context built once from the stored plan, with targeted current-authorization checks per request.

### M6 — Check translations and audit existing Russian labels

Run independent quality checks with bounded repair and optional review.

- Check structure and coverage for every result. Flag polarity, laterality, time, negation, unexpected scripts and context conflicts.
- Verify high-risk items and reproducibly sample others. Bound repair, record unresolved findings, and cap optional human review independently.
- Audit imported labels separately in read-only mode. No automatic edits or human verification by inference.
- Test with synthetic faults and offline verifiers.

### M7 — Benchmark providers and pilot Synthesis Sleep

Use the completed discovery and local-only controls.

- Exercise a deterministic synthetic benchmark in CI. For a permitted local pilot use 40 natural gaps and 40 held-out controls. Prevent glossary, cache and TM leakage.
- Compare critical errors, coverage, unresolved findings, cost and latency. Separate agreement from accuracy.
- Account for 587 missing labels in Sleep while preserving 2,341 existing labels on the inspected snapshot. Then evaluate the top 100 main gaps.
- Record offline evidence separately from any real run. Real data stays local unless rights, explicit authorization and budget allow transmission.

### M8 — Export JSONL and SQLite localization sidecars

Build both deliverable formats with manifest, quality and usage reports.

- Export deterministic ordered JSONL and logically reproducible SQLite. Check parity with source keys, history references, provenance and statuses.
- Preserve colliding native IDs and explicit failures. Reject incomplete release exports unless explicitly partial.
- Verify checksums, atomic writes, no input overwrite, schema versions and repeatable readback.

### M9 — Add OOREP SQLite adapter for Publicum and Kent DE

Reuse the inspected SQLite projection. Defer Boericke prose.

- Support flat paths without inventing parent rows. Preserve zero IDs, duplicate paths, chapter sentinels and raw links.
- Join by dataset and rubric ID. Verify snapshot inventory and report orphan and repeated links separately.
- Test punctuation and malformed paths with synthetic cases. Compare full-path and chapter-context planning for Publicum Sleep.
- Use separate source scopes for EN and DE. Keep alignment and inferred corrections out of this change.

## Beyond M9

Cross-source alignment and contradiction detection, fuzzy or semantic retrieval, local models, TMX and TBX interchange, and separate materia medica adapters remain future work. Do not treat them as dependencies of the first pilot.
