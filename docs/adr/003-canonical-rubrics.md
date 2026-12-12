# ADR-003 — Canonical rubric identity and source adapters

Status: Accepted by the project owner on 2026-12-12

## Context

Synthesis has explicit parents and a native ID collision. OOREP provides flat paths.

## Decision

Scope row keys to a snapshot. Preserve native IDs, separate derived paths and quarantine unresolved joins.

## Consequences

Each adapter must document its row locator and graph checks. Ambiguous selections fail explicitly.
