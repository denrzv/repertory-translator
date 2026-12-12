# ADR-002 — Immutable sources and localization sidecars

Status: Accepted by the project owner on 2026-12-12

## Context

A local source can include existing translations and non-text evidence.

## Decision

Read stable snapshots, retain checksums and export both JSONL and SQLite separately.

## Consequences

Consumers validate snapshot identity and key parity. Corrections can be rolled back without touching the source.
