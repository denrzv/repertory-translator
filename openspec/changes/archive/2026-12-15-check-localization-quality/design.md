# Design

## Context

M5 validates provider mappings before persistence. SqliteRunQueries already reads status and candidate rows together. RunExportService closes that read transaction before publishing. The stored translation unit carries source language, text and context. ADR-002, ADR-005 and ADR-007 govern immutability, provenance and execution.

## Goals / Non-Goals

Keep the existing run and export paths usable offline. Avoid a second quality lifecycle or any change to dispatch, selection and accounting.

## Decisions

- Extend the existing candidate read with indexed plan-item and unit bindings. Check identity against the run and successful work membership, including shared inputs. Compare expected and actual rows so a failed join cannot silently omit a result. Avoid per-candidate queries and extra full-plan reads inside a loop.
- Keep source fields internal. Apply the same small pure check to both consumers after reading the snapshot. Carry only sorted codes into the existing explicit JSONL rendering. Never serialize internal source or context. Preserve rights notices, atomic output and failure accounting.
- Use narrow EN/DE and RU word-boundary cues and digit comparisons. Start with explicit opposites and the pilot patterns. Check ancestors before calling anatomy unsupported. Prefer no finding on ambiguous short forms. Keep examples and counterexamples together in tests.
- Recompute on read from immutable inputs. A stored queue would require migration and invalidation. Retain findings for all rows in exported files and bound only the report sample.

## Risks / Trade-offs

Lexical checks miss paraphrases and can overflag inflections. Use advisory codes and conservative examples. Recalculation can change after a rule update, so retain the original local export for historical comparison. An unchanged binary and snapshot must give identical results.
