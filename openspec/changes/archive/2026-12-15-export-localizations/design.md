# Design

## Context

The export path today:
- `RunCandidateReview` reads the run's candidates in one read transaction (`SqliteRunQueries` `CANDIDATES`), checks their structural integrity and computes `qualityFlags`.
- `RunExportService` checks the output path.
- `JsonlRunExportWriter` writes, fsyncs and hard-link-publishes the rows and returns their SHA-256.

`source_rubric` stores `native_id` untyped, keeping its storage class, with primary key `(snapshot_id, row_key)`. The motivation is in proposal.md, and the behavior is specified in the `cli-contract` requirements "Run export row format and source identity" and "Run export readback".

## Goals / Non-Goals

**Goals:** a self-describing row format, a source-native cross-reference, and verified readback, all on the existing code path.

**Non-Goals:**
- No SQLite sidecar, manifest, sidecar checksum file or new CLI option.
- No change to the summary fields.
- No rows for unsuccessful items. Their accounting stays in the summary, and the plan's row set is available from `plan show --jsonl`.

## Decisions

1. **The format version goes on each row, not in a header line or manifest.**
   - Why: a header line would break "one object per successful candidate", and a manifest adds a second file to publish atomically.
   - Value: the constant `repertory-run-export-v1`. Adding fields later keeps v1, while renaming or removing a field or changing its meaning bumps it.
2. **The native ID comes from one join in the existing query.**
   - Add `JOIN source_rubric sr ON sr.snapshot_id = c.snapshot_id AND sr.row_key = c.row_key` and select `sr.native_id`. The lookup uses the primary key, so it is bounded and keeps the read to one transaction.
   - The candidate record carries the value as the existing domain `TypedValue`/`NativeId`, and the writer emits a JSON integer or string accordingly. A row the join does not find fails structural review with exit 3, like any other broken binding.
   - Alternative: re-reading the source per row. Rejected, because it is N+1 and outside the single read transaction.
3. **Readback is verified by tests, not by a command.**
   - A synthetic test exports with `--json` and then checks each property in the readback requirement.
   - A `run export --verify` command was rejected under YAGNI. Without a consumer, a re-derivable test check is enough.
4. **Documentation and the ADR.**
   - ADR-002 keeps its decision text and gains a dated amendment: "SQLite localization sidecar deferred by owner decision (#7) until a concrete consumer requires it; JSONL `repertory-run-export-v1` is the localization output."
   - README, AGENTS.md, PRD FR-12, the roadmap M8 entry and `database-schema.md` "M8 export" are reworded to match it, so reviewers do not flag the deferral as an ADR violation.
   - `docs/execution.md` gets a short consumer contract: the key, the fields, the rights notice and how to check the SHA-256.

## Risks / Trade-offs

- [A future consumer needs SQLite] → The JSONL is lossless for every exported field. A sidecar can be derived later under a new change, without migrating stored data.
- [A consumer keys on `nativeId`] → The contract states that `snapshotRef` + `rowKey` is the key and that native IDs may collide. A test covers rows that share a native ID.
- [The join adds a dependency on `source_rubric`] → Published snapshots are immutable and protected by foreign keys, so a missing row means a corrupt workspace and correctly fails with exit 3.
