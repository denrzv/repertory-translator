# Delivery roadmap

Follow delivery order M0–M5, M7 Pilot, M6 Lite, optional M8, then post-MVP M9. DeepL is the only real MVP provider; keep the delivered OpenAI adapter dormant and mock for offline tests. Each issue describes a user outcome, not necessarily new code. Prefer existing commands and small experiments; target 3–5 tasks and at most 30 KB of active OpenSpec artifacts for future changes, with justified owner-approved exceptions. Source discovery is complete.

| Stage | Issue | Suggested first change |
|---|---|---|
| M0 | [#1 Bootstrap Java 25 CLI and CI](https://github.com/denrzv/repertory-translator/issues/1) | `bootstrap-java-cli` |
| M1 | [#2 Import Synthesis and synthetic JSONL offline](https://github.com/denrzv/repertory-translator/issues/2) | `import-synthesis` |
| M2 | [#8 Build contextual translation memory and glossary](https://github.com/denrzv/repertory-translator/issues/8) | `translation-memory` |
| M3 | [#9 Plan translation and estimate costs offline](https://github.com/denrzv/repertory-translator/issues/9) | `translation-planning` |
| M4 | [#3 Implement mock, DeepL and OpenAI provider adapters](https://github.com/denrzv/repertory-translator/issues/3) | `add-translation-providers` |
| M5 Lite | [#4 Safe sequential translation pipeline](https://github.com/denrzv/repertory-translator/issues/4) | `execute-translation-runs` |
| M7 Pilot | [#6 Evaluate DeepL quality](https://github.com/denrzv/repertory-translator/issues/6) | Existing CLI; no new code by default |
| M6 Lite | [#5 Validate and flag quality concerns](https://github.com/denrzv/repertory-translator/issues/5) | `check-localization-quality` |
| M8 conditional | [#7 Usable localization sidecar](https://github.com/denrzv/repertory-translator/issues/7) | `export-localizations` if needed |
| M9 post-MVP | [#10 OOREP adapters](https://github.com/denrzv/repertory-translator/issues/10) | `import-oorep` after approval |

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

### M5 Lite — Safe sequential translation pipeline (#4)

- Complete the approved active change with sequential execution, exclusive workspace ownership, verified resume, atomic checkpoints and persistent accounting.
- Preserve rights, explicit opt-in, budget control, local MEMORY revalidation, provenance and source immutability. No blind resend of ambiguous attempts.
- Deliver start/resume/status/reconcile/export and deterministic local JSONL; verify offline end-to-end and crash recovery.
- Defer concurrent scheduling, automatic retries, advanced rollback, external DeepL glossary lifecycle and extra reporting. Explicitly disable remote glossaries without silently altering approved requests. No new OpenAI work.

M5 Lite is complete. See the [archived change](../openspec/changes/archive/2026-12-15-execute-translation-runs). Commands, states, accounting and limits are in [execution.md](execution.md).

### M7 Pilot — Evaluate DeepL quality (#6)

The [synthetic pilot](deepl-pilot.md) supports supervised evaluation only. Review the observed meaning shifts before #5.

- Fixed sample of about 80 labels: for permitted Synthesis, 40 natural gaps and 40 held-out controls, with no reference leakage through TM, glossary or context. Otherwise use synthetic or explicitly permitted material.
- Record coverage, latency, usage, estimated cost and observed terminology/context errors. Assess a small representative subset where possible; agreement is not accuracy.
- Decide whether DeepL is adequate and which checks are necessary. No full-chapter run or new production code required. Rights, opt-in and budget remain mandatory for any external request.

### M6 Lite — Essential translation checks (#5)

After #6. Reuse existing structural checks, flag detectable semantic risks informed by the pilot, provide a basic report and optional bounded review. Test synthetic faults offline. No mandatory paid LLM verifier, automated repair or audit of existing supplied labels. Do not equate heuristic checks with human or clinical validation.

M6 Lite is complete. See the [archived change](../openspec/changes/archive/2026-12-15-check-localization-quality). The `run quality` report, export `qualityFlags` and their limits are described in [execution.md](execution.md#quality-review-m6-lite).

### M8 conditional — Usable localization sidecar (#7)

After #5. Verify the M5 JSONL output, keys, provenance, coverage and quality flags. Owner decision (#7): no consumer requires SQLite, so M8 versions the JSONL rows, adds native IDs and verifies readback; the SQLite sidecar is deferred. Preserve rights, stable source-row identity, checksums, atomic no-overwrite output, explicit partial status and readback. No release-management framework.

M8 Lite is complete. See the [archived change](../openspec/changes/archive/2026-12-15-export-localizations). The localization output contract is in [execution.md](execution.md#localization-output-m8-lite).

### M9 post-MVP — OOREP adapters (#10)

Only after the Synthesis workflow yields usable localization and the owner approves a further source. Reuse inspected projections for Publicum and Kent DE, preserve flat paths, duplicate paths, zero IDs, sentinels, language scope and raw links. Report orphan/repeated links. Start with one source at a time; no cross-source alignment or Boericke prose.

M9 Publicum import is complete. See the [archived change](../openspec/changes/archive/2026-12-15-import-oorep) and the `--adapter oorep` contract in [datasets.md](datasets.md#oorep-sqlite---adapter-oorep-version-1-m9). Kent DE and Boericke need separate owner approval; the SQLite localization export for `resonance` is the next proposed change.

### Deferred enhancements

Only revisit after concrete user need or measured limitation: SQLite localization sidecar, concurrency, automatic retries, advanced rollback and correction workflows, remote glossary lifecycle, external semantic verification/repair, audit of existing translations, extended reporting and additional providers. Do not implement as part of MVP.

## Beyond M9

Cross-source alignment and contradiction detection, fuzzy or semantic retrieval, local models, TMX and TBX interchange, and separate materia medica adapters remain future work. Do not treat them as dependencies of the first pilot.
