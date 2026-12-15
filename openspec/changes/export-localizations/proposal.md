# Proposal

## Why

Issue #7 (M8 conditional) asks for a usable localization output and allows a SQLite sidecar only if the consumer needs one. No consumer has been specified: the PRD leaves the future repertory application out of scope. The `run export` JSONL already carries identity, provenance, quality flags, rights, partial coverage and a SHA-256, with atomic no-overwrite publication. It lacks a declared format version and the source native ID, and no test proves that an exported file reads back consistently with its summary. The owner chose a small JSONL change and deferred the sidecar.

## What Changes

- Every export row declares the row format `repertory-run-export-v1` and carries the source row's typed `nativeId` (JSON number or string, as imported). `snapshotRef` plus `rowKey` remain the identity, because native IDs can collide.
- Readback is specified and verified on synthetic fixtures. The file's SHA-256 equals the reported digest, the row count equals the exported count, and the `(snapshotRef, rowKey, targetLanguage)` keys are unique and equal the successful rows of the run.
- The SQLite localization sidecar is deferred until a concrete consumer needs it. ADR-002 gets an owner-approved amendment, and README, AGENTS.md, PRD FR-12, the roadmap and the database-schema "M8 export" note are aligned with it. The consumer contract goes in `docs/execution.md`.
- Out of scope: a SQLite sidecar, a manifest file, a new command or option, rows for failed or unmatched items, a release framework and any implied redistribution permission.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `cli-contract`: new requirements "Run export row format and source identity" and "Run export readback". The existing "Minimal successful-result JSONL export" requirement is unchanged.

## Impact

- Code: the export row and query (one indexed primary-key join to `source_rubric`) and the JSONL writer. No schema migration, dependency or command changes.
- Tests: the writer, CLI and packaged-JAR export tests, plus a synthetic readback test.
- Docs: `docs/adr/002-immutable-sources.md`, `docs/execution.md`, README, AGENTS.md, `docs/PRD.md`, `docs/roadmap.md` and `docs/database-schema.md`.
- Adding fields to the rows is backward compatible for readers that ignore unknown fields.
- Refs #7.
