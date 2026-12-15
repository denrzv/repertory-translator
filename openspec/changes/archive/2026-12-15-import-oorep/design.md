# Design

## Context

- **Synthesis adapter (`adapter.in.source.synthesis`).** It copies the input into the workspace `tmp/` while hashing it and opens the copy with `mode=ro&immutable=1` and `query_only`. It verifies an allowlisted schema (`SchemaVerifier`) and streams rowid-ordered records (`TableReader`) into the `SourceSink`.
- **Import pipeline.** Graph checks, link resolution, quarantine, digests and the staging and publishing lifecycle are adapter-independent. They already support `FLAT_PATH` snapshots through the JSONL adapter, and the planner already plans `FLAT_PATH` units.
- **The owner's projection** (`resonance`'s `repertory.sqlite`, built from the pinned upstream dump) matched every Publicum count in `docs/discovery/oorep.md` on 2026-12-15. It also contains FTS5, materia medica and statistics tables that this change must ignore.

## Goals / Non-Goals

**Goals:**
- A faithful Publicum snapshot that the existing plan, run and export commands handle unchanged.
- Native `(abbrev, id)` identity that is recoverable for resonance.

**Non-Goals:**
- No new command, option, migration, anomaly type or stored counter.
- No Kent DE acceptance beyond what the generic code path implies.
- No localization SQLite export. It is a follow-up change against resonance's loader, and will amend ADR-002 again.

## Decisions

1. **The dataset ID selects `info.abbrev`.**
   - Snapshot identity (dataset, file digest, adapter, version) stays unambiguous when one file holds several repertories, and the existing JSONL adapter already selects by dataset in the same way.
   - Every snapshot reference, and so every export row, starts with the abbrev.
   - Alternative: a new `--repertory` option. Rejected, because one file imported twice into one dataset with different selections would share a snapshot identity.
2. **Contract `oorep-schema-v1`.** Columns are compared by declared type. Rowid tables are required; the column order is not compared.

   | Table | Columns |
   |---|---|
   | `metadata` | `key TEXT PRIMARY KEY`, `value TEXT NOT NULL`. `schema_version` must be `1`. |
   | `info` | `abbrev`, `title`, `languag` TEXT; `authorlastname`, `authorfirstname` TEXT; `yearr` INTEGER; `publisher`, `license`, `edition`, `access`, `displaytitle` TEXT |
   | `rubric` | `abbrev` TEXT, `id`, `mother`, `ismother`, `chapterid` INTEGER, `fullpath`, `path`, `textt` TEXT |
   | `rubricremedy` | `abbrev` TEXT, `rubricid`, `remedyid`, `weight`, `chapterid` INTEGER |
   | `remedy` | `id` INTEGER, `nameabbrev`, `namelong`, `namealt` TEXT |

   Storage classes: IDs, grades and chapter IDs are integer; `id` is never null; text columns are text or null. Every other table, including `rubric_search*`, `mm*` and `sqlite_stat*`, is never queried. The schema fingerprint is `oorep-schema-v1`.
3. **Row key `r<rowid>`, as for Synthesis.** Row keys are scoped to the snapshot, which pins the file digest (ADR-003), so a regenerated projection becomes a new snapshot. Consumers join on `nativeId` within the abbrev, as resonance does. The always-null `mother`, `ismother`, `path` and `textt` columns stay only in the row's raw fields.
4. **One scope `ALL`, with the native `chapterid` as the chapter ID.** The existing `--chapter` filter then selects a chapter, for example for a supervised first chapter run. `-1` is kept as a value. Chapter names are not derived from paths.
5. **Repeated links are counted by the opt-in check only.** The rows are kept, which matches Synthesis, and orphan links use the existing `MISSING_REFERENCE` quarantine. A product-level repeated-link counter would need a stored field or a migration for no consumer.
6. **Shared readers.** `SchemaVerifier` and `TableReader` move from `synthesis` into the shared `adapter.in.source` package, as `StrictText` already did, and are parameterized by contract. Synthesis behavior and its tests stay unchanged. The two adapters do not depend on each other, which keeps the ArchUnit "Independent adapters" rule satisfied.
7. **Rights stay explicit.** The `info.license` text is kept as a reference record, but it never sets `--rights` or `--license-evidence`.

## Risks / Trade-offs

- [The projection is regenerated with different rowids] → It becomes a new snapshot with a new digest, and the native IDs stay stable for consumers.
- [A large copy at import time (about 93 MB)] → This is the same single sequential copy as Synthesis, inside the workspace `tmp/`, and it is removed afterwards.
- [Kent DE has a zero ID and the `de` language] → Both are covered by synthetic fixtures. A real Kent DE import still needs its own owner approval and expectations.
- [Real data exposure through the implementer] → Fixtures are synthetic and built in tests. Only the supervisor runs the opt-in check locally, and it prints counts only.
