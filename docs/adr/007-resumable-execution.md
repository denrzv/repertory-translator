# ADR-007 — Resumable execution and budget control

Status: Accepted by the project owner on 2026-12-12

## Context

HTTP dispatch can succeed even if local persistence fails.

## Decision

Reserve before dispatch, checkpoint outcomes, reconcile ambiguous attempts and bound retries. Keep HTTP outside SQLite transactions.

## Consequences

A run may pause with unresolved charges. No exactly-once billing guarantee is assumed.
