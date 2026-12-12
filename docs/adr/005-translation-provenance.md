# ADR-005 — Translation provenance and quality

Status: Accepted by the project owner on 2026-12-12

## Context

Imported and generated text can both contain errors.

## Decision

Preserve immutable revisions and track origin, identity, match, evidence and quality independently. Audit supplied values without overwriting them.

## Consequences

Corrections can invalidate dependent candidates. Only explicit human review grants human verification.
