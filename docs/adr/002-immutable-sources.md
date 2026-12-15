# ADR-002 — Immutable sources and localization sidecars

Status: Accepted by the project owner on 2026-12-12

## Context

A local source can include existing translations and non-text evidence.

## Decision

Read stable snapshots, retain checksums and export both JSONL and SQLite separately.

## Consequences

Consumers validate snapshot identity and key parity. Corrections can be rolled back without touching the source.

## Amendment — 2026-12-15 (issue #7)

Owner decision: no consumer requires a SQLite localization file, so it is deferred until one does. The localization output is the `run export` JSONL in format `repertory-run-export-v1`. Rows are keyed by snapshot reference, row key and target language and carry the typed native ID. Consumers validate the snapshot reference, the file SHA-256 and key uniqueness. A later SQLite sidecar needs its own change and must keep field parity with the JSONL.
