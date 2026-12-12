# Design

## Context

M0 delivered a Picocli root command with no subcommands. It also delivered a protected stderr channel (`RedactingWriter`), exit codes 0, 1 and 2, ArchUnit rules covering package placement, inward dependencies, independent adapters, network APIs only in `adapter.out` and a framework-free domain, and a shaded executable JAR tested by `CliJarIT` with empty-stderr assertions. The empty layer packages `domain`, `application`, `adapter.in.cli` and `adapter.out` exist. JDBC and Jackson are not yet dependencies.

M1 constraints come from ADR-001 (JDBC repositories, explicit transactions, plain constructors), ADR-002 (stable read-only snapshots with checksums), ADR-003 (snapshot-scoped row keys, native IDs preserved, quarantined joins), `docs/database-schema.md` (M1 table group and invariants) and `docs/discovery/synthesis.md`. Discovery found 248,583 rubrics, 1,787,993 remedy links, depth 12 and one duplicated native ID. The source schema was verified read-only against the local snapshot on 2026-12-12 (task 0.1, D4). For motivation and scope see `proposal.md`. Requirements are in the delta specs.

## Goals / Non-Goals

**Goals:**
- One import pipeline that is the same for every adapter: check paths, lock, check stability and fingerprint, read, stage, validate, derive paths and eligibility, compute the content digest, re-check the source, publish. Adapters differ only in how they read.
- Write in bounded batches, with no long transaction, while a snapshot stays invisible until published.
- At most one mutating process per workspace, with crash recovery that never touches another process's work or any file the application does not own.
- Deterministic content digests that make fixture tests reproducible regardless of SQLite file bytes.
- Coverage computed from stored data, never from source views that substitute English for missing Russian labels.

**Non-Goals:**
- Fast incremental re-import or diffing between snapshots. A changed file is simply a new snapshot.
- Amending rights or metadata after registration (M2).
- Resolving `see_also`, notes, images, remedy codes or author codes. They are stored verbatim only.
- Parallelism inside one import. Import is single-threaded. Concurrent processes are serialized by the workspace lock (D13), not coordinated.
- Repairing anomalies. Quarantine records what is wrong and limits eligibility; it never edits source values (D14).

## Decisions

### D1 — Dependencies

Add `org.xerial:sqlite-jdbc` 3.54.1.0 (released 2026-10-29) and `tools.jackson.core:jackson-databind` 3.3.0 (released 2026-11-08), both at compile scope.
- **Jackson 3 over 2.x:** this is a greenfield module on Java 25. Jackson 3 has unchecked exceptions and strict defaults, and the 2.x line would be a later migration.
- **sqlite-jdbc 3.55.0.0 not chosen:** it was published on 2026-12-09, too recently to adopt.
- **At apply:** re-check that both versions resolve, pass `dependencyConvergence` (Jackson 3 depends on `jackson-annotations` 2.x, so pin it in `dependencyManagement` if they diverge), and run on JDK 25 on macOS arm64 and Linux x64.

Alternatives: hand-written JSON parsing was rejected for its strictness and maintenance risk. A separate migration tool (Flyway or Liquibase) was rejected because one SQL file and a 60-line runner cover M1, and ADR-001 asks for plain JDBC.

### D2 — Packages and ports

| Layer | Package | Contents |
|---|---|---|
| domain | `domain.source` | value records `DatasetId`, `SnapshotRef`, `RowKey`, `NativeId`, `StructureKind`, `RightsDecision`, `Rights`, `SourceRubric`, `SuppliedLocalization`, `RemedyLink`, `ReferenceRecord`, `ChapterRecord`, `TypedValue` |
| domain | `domain.source.graph` | `GraphValidator`, `ValidationResult`, `Anomaly`, `AnomalyType`, `QuarantineReason`, `Eligibility`, `RubricPath`, `PathDigest`, `CanonicalEncoder` |
| domain | `domain.coverage` | `CoverageCalculator`, `ScopeCoverage`, `Scope`, `Text` (blank test, code-point count) |
| application | `application.importing` | `ImportSnapshotService`; ports `SourceReader`, `SourceReaders` (lookup by adapter ID), `SnapshotStore`, `WorkspaceGuard` (path checks and lock), `InputFingerprinter` (default SHA-256 implementation over `java.nio`); typed failures `InputRejected`, `WorkspaceRejected`, `InvalidRequest` |
| application | `application.coverage` | `CoverageService`; port `SnapshotQueries` |
| adapter.in | `adapter.in.source` (shared strict UTF-8 helpers), `.synthesis`, `.jsonl` | `SourceReader` implementations |
| adapter.in | `adapter.in.cli` | `ImportCommand`, `CoverageCommand`, text and JSON renderers |
| adapter.out | `adapter.out.sqlite` | `SqliteWorkspace` (open, pragmas, migrations), `SqliteSnapshotStore`, `SqliteSnapshotQueries` |
| adapter.out | `adapter.out.filesystem` | `LocalWorkspaceGuard` (path safety, `workspace.lock`, managed temporary files) |
| bootstrap | `bootstrap` | wiring through a Picocli `IFactory` that builds commands with their services |

Source readers go in `adapter.in.source`, as named in `docs/architecture.md`, because source data flows into the system. They implement an application port, so the dependency still points inward and the existing ArchUnit rules accept it. `synthesis` and `jsonl` are sub-packages of one adapter slice (`adapter.in.source`), so they may share the strict-decoding helper. The CLI slice never references them. Bootstrap wires them. The Synthesis reader obtains its private copy location from `WorkspaceGuard`, so only one class creates or deletes managed files.

Alternative: putting readers in `adapter.out` (classic "driven adapter") would contradict the documented package list for no practical benefit.

### D3 — Import pipeline

`ImportSnapshotService.importSnapshot(request)`:
1. **Validate the request, without mutating anything:** dataset ID pattern, rights syntax, and the path checks of D13 (input exists and is a regular file, input not inside the workspace, input not identical to any existing managed file). Failures map to exit code 2. Nothing is created yet.
2. **Lock:** create the workspace directory if it is missing, then acquire the exclusive workspace lock (D13). If another process holds it, fail with `WorkspaceRejected` (exit 3) without touching any other file. Every later step runs while the lock is held, and the lock is released in `finally`.
3. **Re-check and recover:** resolve the supplied input once to its real path (the *canonical source*) and repeat the D13 identity checks with it against managed files that may have appeared before the lock was acquired. Every later step fingerprints, reads and stability-checks the canonical source, never the supplied path, so a symbolic link is followed exactly once. Open or create the workspace and apply migrations (D5). Then remove abandoned `STAGING` snapshots in batched deletes and abandoned managed temporary files (D13). Holding the lock guarantees that both belong to a process that no longer runs.
4. **Fingerprint and check stability:** run the reader's source stability check (for Synthesis, no `-wal`, `-shm` or `-journal` beside the input, D4), take the input fingerprint (SHA-256, size, file key and modification time), then run the stability check again and compare size, file key and modification time with the values taken before hashing. Any failure is the hard error "source changed during import" or "source is not a stable snapshot" (exit 3). Then look up the identity `(dataset, sha256, adapterId, adapterVersion)`. If it is already published, compare the metadata options (different means exit 2), then apply the same pre-publish re-check as step 8 before reporting: take a second full fingerprint (SHA-256, size, file key and modification time), compare it with the first, and run the stability check again. Only then report `ALREADY_REGISTERED` and exit 0. The `ALREADY_REGISTERED` path therefore runs exactly the checks of a new import, minus reading the records, never reports a snapshot for an input that changed or gained a sidecar during the check, and writes nothing.
5. **Stage:** insert a `STAGING` snapshot row, then stream the reader's records into the store in batches of 5,000 rows. Each batch is one transaction. Readers yield chapters, then all rubrics, then remedy links, then reference records. While rubrics stream, only the light graph nodes are kept in memory (D8). When the first remedy link arrives, the native-ID index is complete, so each link is resolved as it streams, and no second pass over links is needed.
6. **Validate and derive:** run `GraphValidator` on the nodes. A hard error leads to the cleanup in step 10. Otherwise write the derived paths, eligibility (D14) and the anomalies in batches.
7. **Content digest:** compute the content digest (D7) from the staged rows. It reads only the workspace, never the source.
8. **Re-check the source** immediately before publishing: resolve the supplied path again and require the same canonical source, re-fingerprint it and run the reader's stability check again. A supplied symbolic link that now resolves to another file, a different digest, size, file key or modification time, a digest of the bytes the reader consumed that differs from step 4, or a sidecar that appeared during the import is a hard error.
9. **Publish** in one short transaction: set status `PUBLISHED`, the counts and the content digest.
10. **On any hard error before publication** (steps 5 to 9, including a failed publish transaction), delete the staged rows in batches, then the snapshot row, delete this run's managed temporary file, and rethrow `InputRejected`, which maps to exit code 3. The lock is released last.
11. **After publication** the snapshot is immutable. A later failure, such as reading the published snapshot back for the result, is reported but triggers no cleanup. As defense in depth, the store's discard reads the snapshot status before deleting anything: it is a no-op for a missing snapshot, refuses a `PUBLISHED` one with an error that is attached to the original failure, and restricts every batched child delete to a snapshot that is still `STAGING`. So even an ambiguous publish failure, where the commit succeeded but an error was still raised, cannot delete or change a published snapshot.

`SourceReader` yields a typed stream of `SourceItem`s (`Chapter`, `Rubric`, `RemedyLinkRow`, `Reference`) and reports adapter metadata: ID, version, structure kind, source language, schema fingerprint and the SHA-256 of the input bytes it consumed. It also exposes `checkSourceStable(Path input)`, an adapter-specific check that reads no content and throws `InputRejected` when the file is not a stable snapshot. The Synthesis reader checks for sidecar files (D4); the JSONL reader has nothing extra to check. The service, not the reader, decides when the check runs (steps 4 and 8), so the new-import and `ALREADY_REGISTERED` paths share it. Readers throw `InputRejected` with a diagnostic that identifies the record by line, row key or native ID, never by label text.

### D4 — Synthesis reading through a private copy

The adapter never lets SQLite open the user's file:
- It rejects the input if `<file>-wal`, `<file>-shm` or `<file>-journal` exists beside the input's real path (the canonical source of D3, resolved again by the adapter itself, so a symbolic link to a WAL-mode database is checked beside its target, where SQLite would look), because the committed content may not be in the main file alone. This is its `checkSourceStable` check. The service runs it before and after fingerprinting (D3 step 4), which also covers the `ALREADY_REGISTERED` path, and again after reading, immediately before publishing (D3 step 8). A sidecar created by another program while the import runs is therefore detected before anything is published or reported.
- It copies the input byte by byte into a managed temporary file (D13) while hashing. The copy's digest is the consumed-bytes digest, and it must equal the step 4 digest.
- It opens the copy with `jdbc:sqlite:file:<copy>?mode=ro&immutable=1` and `PRAGMA query_only=ON`, then runs `PRAGMA encoding` (must be `UTF-8`) and `PRAGMA quick_check` (must be `ok`).
- It deletes the copy in a `finally` block. A copy left by a crash is removed by the next import under the lock.

This rules out sidecar creation, locking and accidental writes by SQLite on the original, including for a WAL-mode database file, whose read-only open would otherwise need a `-shm` file. Step 8 still re-checks the original and its sidecars, to detect a concurrent change.

Alternative: opening the original with `mode=ro` was rejected, because it can create `-shm` files for WAL-mode databases, and it couples correctness to locking semantics on a file we do not own. The cost of the copy is temporary disk space of one input size (about 200 MB for the inspected snapshot), which is acceptable for a local single-user tool.

**Verified schema contract (task 0.1).** Inspected read-only (`mode=ro&immutable=1`, schema and aggregate statistics only, no row content kept) on the local snapshot. That file has `user_version` 0, `application_id` 0, journal mode `delete`, UTF-8 encoding and `quick_check` `ok`, and no sidecar files. No table is `WITHOUT ROWID`. No foreign keys, triggers or `CHECK` constraints are declared.

| Table | Declared columns (name type, in source order) | Key | Rows in inspected snapshot |
|---|---|---|---:|
| `chapter` | `id integer primary key, name text, name_ru text` | `id` is the rowid alias | 43 |
| `rubric` | `id int, parent_id int, chapter_id int, level int, text text, see_also text, n_remedies int, n_children int, text_ru text, comment_ru text, text_ru_source text` | none declared; implicit rowid; `id` is not unique | 248,583 |
| `rubric_remedy` | `rubric_id int, remedy_code int, grade int, author_code int, flags int` | none declared; implicit rowid | 1,787,993 |
| `remedy` | `code integer primary key, abbreviation text, full_name text, name_source text` | `code` is the rowid alias | 2,375 |
| `author` | `code integer primary key, tag text, name_source text` | `code` is the rowid alias | 956 |
| `note` | `rubric_id int, remedy_code int, grade int, author_code int, type int, text text` | none declared; implicit rowid | 778,351 |
| `rubric_image` | `rubric_id int, file text` | none declared; implicit rowid | 346 |

Other objects in the file are not read: the views `rubric_path`, `rubric_path_ru` (which substitutes English for missing Russian labels) and `rubric_remedy_named`, and five non-unique indexes. A sibling variant file without `rubric.text_ru_source` exists locally. Under contract version 1 it is rejected as schema drift, by design.

**Matching.** For each allowlisted table, `PRAGMA table_xinfo` must return exactly the contracted set of column names, each with the contracted declared type (compared case-insensitively after trimming) and primary-key position. Column order is not compared. A missing table, missing column, extra column, changed declared type or changed key, a generated or hidden column (`hidden` ≠ 0), or a `WITHOUT ROWID` table, is schema drift. `table_xinfo` is used rather than `table_info` because the latter omits generated columns, and a generated column named `rowid` would otherwise shadow the physical rowid that is the row key and source position. Indexes and views are outside the contract.

**Storage classes.** SQLite does not enforce declared types, so each value's `typeof()` is checked against the contract. These are the observed classes, and anything else is a hard error that names table, column and rowid but no value:

| Column group | Allowed storage classes |
|---|---|
| `rubric.id`, `chapter_id`, `level`, `n_remedies`, `n_children`; all `rubric_remedy` columns; `chapter.id`, `remedy.code`, `author.code`, `note.rubric_id`, `note.type`, `rubric_image.rubric_id` | `integer` |
| `rubric.parent_id`; `note.remedy_code`, `note.grade`, `note.author_code` | `integer`, `null` |
| `rubric.text`, `chapter.name`, `note.text`, `rubric_image.file` | `text` |
| `rubric.see_also`, `text_ru`, `comment_ru`, `text_ru_source`; `chapter.name_ru`; `remedy.abbreviation`, `full_name`, `name_source`; `author.tag`, `name_source` | `text`, `null` |

No column is declared or stored as BLOB or REAL in the inspected snapshot (0 values), so contract version 1 admits neither. Integers are read with `getLong`. Text is read as `CAST(col AS BLOB)` and decoded with a `CharsetDecoder` set to `REPORT`, so invalid UTF-8 is a hard error, never a replacement character. All text columns of the inspected snapshot decode strictly, with no BOM and no NUL.

**Keys and conventions (verified).**
- *Row key:* `r<rowid>` from `rubric`'s implicit rowid, read as `SELECT rowid, … FROM rubric ORDER BY rowid`. The source position is the rowid. Rowids are 1..248,583 without gaps, and `id` differs from `rowid` on 248,232 rows, so the native ID is never used as a key. An implicit rowid may change if the source tool runs `VACUUM`, which is acceptable because row keys are snapshot-scoped (ADR-003).
- *Root:* `parent_id IS NULL` (43 rows, one per chapter, all at `level` 1). There is no sentinel value: `parent_id = 0` does not occur, and any value without a match is `MISSING_PARENT`.
- *Physical order:* 21,267 rubrics precede their parent in rowid order (under 4,449 distinct parents). Graph validation and coverage therefore never assume parent-before-child order (D8, D11).
- *Native IDs:* one `id` value occurs on two rows, both labeled leaves in the main scope. There are no missing parents, level mismatches or chapter mismatches.
- *Supplied values:* `text_ru` and `text_ru_source` are both null on 66,228 rows and both non-null on 182,355 rows. No supplied label is empty or whitespace-only. Source tags have the form `<edition> <method>`, with three methods: `path`, `parent+text` and `text`. `comment_ru` is present on 234 rows. `chapter.name_ru` is a supplied Russian chapter name, present for 38 of 43 chapters, and is stored verbatim as a supplied value.
- *Scopes:* chapter 1 (`Personal`) has 1 rubric, and chapter 43 (`Old Symptoms`) has 69,541 rubrics, no remedy links and an unlabeled root. Chapters 2–42 hold 179,041 rubrics. Every `rubric.chapter_id` has a `chapter` record.

**Reference relationships (logical only, none declared).**

| Relation | M1 handling | Inspected snapshot |
|---|---|---|
| `rubric.parent_id` → `rubric.id` | resolved (D8) | 0 missing, 0 ambiguous |
| `rubric.chapter_id` → `chapter.id` | used for scope and display name, not resolved further | 0 missing |
| `rubric_remedy.rubric_id` → `rubric.id` | resolved (D8) | 0 missing, 1 ambiguous (the duplicated ID) |
| `rubric_remedy.remedy_code` → `remedy.code`, `author_code` → `author.code` | verbatim, unresolved | 0 missing |
| `note.rubric_id`, `note.remedy_code`, `note.author_code`; `rubric_image.rubric_id` | verbatim, unresolved | 2,454 notes name an author code with no `author` record |

The contract is one immutable value in `adapter.in.source.synthesis`. Its canonical form is the schema fingerprint stored with the snapshot (D7). The adapter version starts at `1`. Any later contract change bumps it, so the same file then becomes a new snapshot instead of being reinterpreted silently. A rubric's scope is `MAIN` when its `chapter_id` is from 2 to 42, and `CHAPTER:<id>` otherwise. `rubric_remedy` is read `ORDER BY rowid`, with `source_position` = rowid, and the same holds for each reference table.

### D5 — Workspace store

- **Location:** `<workspace>/workspace.sqlite`. Managed files are exactly `workspace.sqlite`, its transient `workspace.sqlite-journal`, `workspace.lock` and the entries of `tmp/` that match the D13 naming pattern.
- **Connection settings:** every workspace connection, including the read-only connection of `coverage` and the migration preflight connection, runs `PRAGMA foreign_keys=ON`. Writing connections also set `busy_timeout=5000`, `journal_mode=DELETE` and `synchronous=FULL`, but only after the preflight below has accepted the workspace. The rollback journal leaves no persistent sidecars, and a reading command (`coverage`) opens with `mode=ro`, so it never changes the database bytes, as the cli-contract scenario requires.
- **Opening without creating:** a non-creating open checks that the file exists first, so a missing workspace gives exit 3 and creates nothing.

**Migrations.** The scripts are `db/migration/V<NNN>__<name>.sql` resources, listed in a bundled index file so they can be found without scanning the class path. `schema_migration(version, name, sha256, applied_at)` records each one. On open, the runner checks every recorded row against the bundled scripts: an unknown version or a checksum mismatch is `WorkspaceRejected`, which maps to exit 3, before any write. For a writing open of an existing, non-empty `workspace.sqlite`, this check first runs as a **preflight** on a separate `mode=ro&immutable=1` connection, before the writing connection is opened, so no lock, journal, sidecar, pragma or journal-mode change can touch a rejected workspace. The immutable read is safe only because it runs under the workspace lock, where no other writer exists. Two cases need care. A `workspace.sqlite-wal` file means committed content may live outside the main file; the application never creates one, so the workspace is rejected unchanged instead of being checkpointed. A rollback journal that may be hot, that is one that starts with the journal magic number, means the main file may hold a partial transaction. The preflight is then skipped, and the writing connection, with only connection-level pragmas (`foreign_keys`, `busy_timeout`) set, checks the history first; its first read is SQLite's rollback to the last committed state. `journal_mode` and `synchronous` run only after that check. An empty journal or one with a zeroed header is not hot and does not skip the preflight. A WAL-mode database beside a possibly hot journal was never written by this application and is rejected unchanged.

**Reading commands** never take the lock and must work during an active import, so they never use `immutable=1`: the database may be changing, and rollback-journal locking keeps a `mode=ro` read consistent. A `mode=ro` open of a WAL-mode database can create `-wal` and `-shm` files, so before SQLite opens anything a reading command rejects, from the file system and the 100-byte database header alone (file format bytes 18 and 19 equal to 2), a `workspace.sqlite-wal` file or a database in WAL mode. The next import returns a compatible WAL-mode workspace to `journal_mode=DELETE`. A compatible workspace that was switched to WAL mode outside the application, with no `-wal` file, passes the preflight and is returned to `journal_mode=DELETE`. Pending scripts are then applied, each in its own transaction, only while the workspace lock is held. Read-only commands refuse a workspace with pending migrations instead of migrating it, and tell the user to run an import.

**V001 tables** (the M1 group of `docs/database-schema.md`, plus what the specs need):

| Table | Key | Notes |
|---|---|---|
| `dataset` | `dataset_id` | |
| `dataset_snapshot` | `snapshot_id` (integer) | unique `snapshot_ref`; unique `(dataset_id, input_sha256, adapter_id, adapter_version)`; metadata, three rights columns with CHECK constraints, `status` CHECK in (`STAGING`, `PUBLISHED`), counts, `content_digest`, `content_digest_version` |
| `source_chapter` | `(snapshot_id, source_position)` | native ID, display name, supplied Russian name, `raw_json`, scope |
| `source_rubric` | `(snapshot_id, row_key)` | index `(snapshot_id, native_id)`; `source_position`, `parent_native_id`, `chapter_native_id`, `level`, `ordinal`, `source_text`, `supplied_ru`, `supplied_comment_ru`, `supplied_ru_source`, `raw_json`, `scope` |
| `rubric_path` | `(snapshot_id, row_key)` | `kind` (`RESOLVED`, `UNRESOLVED`, `FLAT`), `parent_row_key`, `depth`, `ancestors_json`, `path_digest`, `unresolved_reason`, `eligibility` (`ELIGIBLE`, `QUARANTINED`), `quarantine_reasons_json`. A composite FK `(snapshot_id, parent_row_key)` to `source_rubric` enforces that parents stay inside the snapshot. |
| `source_remedy_link` | `(snapshot_id, source_position)` | `rubric_native_id`, `remedy_native_id`, `grade`, `author_code`, `flags`, `raw_json`, `resolved_row_key` (composite FK), `resolution` (`RESOLVED`, `AMBIGUOUS`, `MISSING`), `eligibility`, `quarantine_reasons_json` |
| `source_reference_record` | `(snapshot_id, table_name, source_position)` | `record_json` |
| `import_anomaly` | `(snapshot_id, seq)` | `type`, `row_keys_json`, `native_id`, `source_position` (the line for JSONL, the rowid for Synthesis), `detail` (never label text) |

Supplied values live in `source_rubric` and `source_chapter` columns rather than in a translation table. They are source facts, and the M4–M5 candidate tables will reference them as `IMPORTED` evidence. `raw_json` holds the full typed record for verbatim preservation. It is not the digest input (D7). No `ON DELETE CASCADE`: cleanup deletes explicitly in batches, so the transactions stay short.

Alternative: WAL journal mode would give better write throughput, but readers would need a writable `-shm`. Rollback journal mode is fast enough for a single writer.

### D6 — JSONL reading

The adapter reads the file as bytes and splits on `\n`, with a trailing `\r` stripped, so that it controls line numbers. It hashes every byte it consumes, which yields the consumed-bytes digest (D3). It decodes each line strictly as UTF-8 and rejects a BOM at offset 0. A single final newline is allowed, and any other empty line is a hard error. Each line is parsed by a Jackson 3 `JsonParser` with `STRICT_DUPLICATE_DETECTION`, read into a `JsonNode`, and validated against an explicit field table: name, required, and allowed JSON types. Unknown fields are errors. Strings are scanned for unpaired surrogates. `metadata` is stored as compact JSON, preserving key order. Floating-point numbers are read as `BigDecimal` with their scale kept (`JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS` on, `STRIP_TRAILING_BIGDECIMAL_ZEROES` off), so no value is rounded to `double`, overflows to infinity or underflows to zero; integers are already exact. A number may be written in a different but equal notation (`1e400` as `1E+400`). Records of other datasets pass the same record-level validation as selected ones (syntax, the field table, a valid `structure` value, and `parentId` and `level` absent or null in a `FLAT_PATH` record), are counted, and are kept only in a `Set<NativeId>` used for `PARENT_OUT_OF_SCOPE` detection. Rules that compare records, one structure kind and one source language per dataset, apply within the selected dataset only. The row key is the record's `rowKey`. The source position is the line number. `ordinal` is kept when given. The schema fingerprint is the fingerprint of the field table. The adapter version is `1`. A root is a record whose `parentId` is `null` or absent.

### D7 — Digests and snapshot reference

All digests are SHA-256, written as lowercase hex.

**Snapshot reference.** The reference is `<dataset>:<adapter>:<adapter-version>:<full 64-hex input digest>`. It is a function of the snapshot identity and therefore collision-free within a workspace. The unique index on the identity also makes it unique. No truncated form is stored or accepted, so there is no prefix-collision handling to get wrong. `--snapshot` takes the full reference, which the import summary prints.

**Canonical typed encoding (`canon-v1`).** All structured digests use one byte encoding. A value is a type tag followed by its payload:

| Tag | Type | Payload |
|---|---|---|
| `0x00` | NULL | none |
| `0x01` | INTEGER | 8 bytes, big-endian two's complement (`long`) |
| `0x02` | TEXT | 4-byte big-endian length in bytes, then the UTF-8 bytes, unnormalized |
| `0x03` | BLOB | 4-byte big-endian length, then the bytes (defined for completeness; M1 adapters never produce one) |
| `0x04` | LIST | 4-byte big-endian element count, then each element as a value |

There is no REAL tag: M1 contracts admit no floating-point values. A record is the tag `0x10`, a TEXT section name, a 4-byte field count, then its fields as values in the declared order below. Field values never borrow a separator, so record and field boundaries are unambiguous. An integer native ID and a text native ID with the same digits encode differently, which keeps the source value verbatim.

**Path digest.** It is computed over the TEXT `repertory-path-v1`, followed by a LIST with one element per row from the root to the row, both included. Each element is a LIST of two values: the native ID, typed as read, and the source text. Flat rows and `UNRESOLVED` rows have no path digest.

**Content digest.** It is computed over the TEXT `repertory-content-v1`, then a header record (`dataset_id`, `adapter_id`, `adapter_version`, `structure_kind`, `source_language`, `schema_fingerprint`), then sections in this fixed order, each record in ascending source position, and finally the byte `0xFF`:

| Section | Fields in order |
|---|---|
| `chapter` | source position, every contract column in name order |
| `rubric` | source position, row key, every contract column in name order (for JSONL: the record-contract fields in name order, with `metadata` as its stored compact JSON TEXT) |
| `path` | row key, kind, parent row key, depth, ancestors as LIST of TEXT, path digest, unresolved reason, eligibility, quarantine reasons as LIST of TEXT in name order |
| `remedy_link` | source position, every contract column in name order, resolution, resolved row key, eligibility, quarantine reasons |
| `reference` | table name, source position, every contract column in name order (tables in name order) |
| `anomaly` | sequence, type, row keys as LIST, native ID, source position, detail |

Absent values are NULL, never an empty string. The input digest, file size, rights, edition, license evidence, file name, import time and workspace identifiers are excluded, so the digest describes content only and is identical across workspaces.

**Physical versus logical identity.** The two identities answer different questions and are kept apart:
- *Snapshot identity* `(dataset, input_sha256, adapter, adapter_version)` and the snapshot reference identify the physical input. They keep `input_sha256`, so a file whose bytes differ is always a new snapshot (`Snapshots are immutable`), and an unchanged file is `ALREADY_REGISTERED`.
- *Content digest* identifies the logical content as the adapter read it. It excludes `input_sha256`, so two SQLite files with different bytes but equal contracted content (for example after a different `page_size`, a changed `user_version`, a rebuilt index or free pages) have the same content digest, while still being two snapshots with different references. Comparing content digests is how later milestones and the tests tell "same data, different file" apart from "changed data".

`dataset_snapshot.content_digest_version` stores `canon-v1`.

**Input digest:** over the raw file bytes. **Schema fingerprint:** for Synthesis, the `canon-v1` digest of the TEXT `synthesis-schema-v1` and a LIST of tables in name order, each a LIST of `(name, columns)` where columns is a LIST of `(name, declared type in lower case, primary-key position, allowed storage classes as LIST of TEXT in name order)` in name order. For JSONL, the digest of the TEXT `jsonl-record-v1` and the record-contract field table in name order.

### D8 — Graph validation

The validation is pure domain code:
1. Index native ID to the list of row keys, and fail on a duplicate row key. Emit `DUPLICATE_NATIVE_ID` for every native ID with more than one row.
2. Resolve each parent within the dataset: zero, one or several matches, plus an out-of-scope check against the foreign-ID set. Only a single match becomes a resolved edge.
3. Detect cycles with an iterative three-color walk over the resolved edges. It is not recursive, so deep inputs cannot overflow the stack, and it reports the cycle members.
4. Check level and chapter consistency of every resolved edge.
5. Order the rows topologically: build the child lists of the resolved edges, then traverse them breadth-first, starting from rows without a resolved parent in ascending source position. This order is independent of source order, so a child that precedes its parent physically is still processed after it.
6. In that order, compute each row's path, depth and eligibility from its parent's (D14). A path of more than 256 rows from the root to the row (depth over 255, where a root has depth 0) is the hard error `DEPTH_LIMIT_EXCEEDED`, which bounds path materialization. The inspected snapshot reaches level 12, which is depth 11.

Remedy links are then resolved through the same native-ID index (D3 step 5). Anomalies are emitted in the source order of their first row, so the anomaly sequence is deterministic.

**Complexity and memory.** Indexing, resolution, cycle detection and topological ordering are O(n + e) for n rows and e resolved edges. Materializing paths is O(Σ depth): every row stores its ancestor list and its path digest hashes the whole chain from the root. That is O(n·d) for maximum depth d, and O(n²) for an unbounded chain, which the depth limit prevents. Link resolution is O(m) for m links. For the inspected snapshot (n = 248,583, d ≤ 12, m = 1,787,993) this means at most about 3 million ancestor entries. The in-memory state is one light node per row (row key, native ID, parent native ID, level, chapter, plus the parent index and child list), estimated at 50–100 MB of heap. Links and reference records are streamed and not retained. The apply evidence records the measured peak heap and duration of the opt-in real-snapshot run once. No incremental hashing or other optimization is planned unless that measurement shows a problem.

### D9 — Native access for SQLite JDBC

sqlite-jdbc loads a JNI library through `System.load`. On JDK 24 and later this prints a restricted-method warning to stderr unless native access is enabled. That would break the empty-stderr contract checked by `CliJarIT`. The fix:
- add `Enable-Native-Access: ALL-UNNAMED` to the shaded JAR manifest
- add `--enable-native-access=ALL-UNNAMED` to the Surefire and Failsafe `argLine`
- load the driver lazily, only in commands that open a database, so that `--help` and `--version` stay unaffected and create no files (offline startup)

The library is extracted to `java.io.tmpdir`, as the driver does by default. This is documented. Apply must verify the absence of the warning on both CI platforms through the existing JAR tests.

### D10 — CLI mapping and output

`import` and `coverage` are Picocli subcommands of `RepertoryCommand`, with options as in the cli-contract delta. Typed application failures are mapped by an `IExitCodeExceptionMapper` together with a small handler: `InvalidRequest` gives exit 2, and `InputRejected` and `WorkspaceRejected` (including a held workspace lock) give exit 3. Each writes its safe message, which by construction holds no label text or secrets, as one line through the existing redacting stderr channel. Any other throwable still goes to `InternalErrorReporter`, giving exit 1.

`ExitCodes` gains `DATA_REJECTED = 3`, and the README exit-code table is updated.

JSON output is rendered by Jackson from renderer-local records with explicit property order. Text output is a fixed-format table. stdout receives only the result, and nothing else is printed during import, so there are no progress lines.

### D11 — Coverage computation

`SnapshotQueries` streams the rows of one published snapshot as `(row_key, source_position, scope, parent_row_key, path kind, depth, eligibility, supplied label is blank, source code points, has eligible resolved remedy link)`. `CoverageCalculator` does not rely on the stream order. It sorts `RESOLVED` rows by `(depth, source_position)`, which is a topological order because a resolved parent always has depth one less than its child. Then it evaluates:

- `FLAT`: `complete = labeled(row)`
- `UNRESOLVED`: `complete = false`, and the row is counted as unresolved
- `RESOLVED`: `complete = labeled(row) && (parent == null || complete(parent))`, where the parent is always `RESOLVED` and already evaluated

`labeled` means the supplied label is non-blank. "Blank" means the value is null or every code point is Unicode `White_Space`. Eligibility does not change label or path counts (D14), and quarantined rows are counted separately. The calculator aggregates by scope: `MAIN` first, then `CHAPTER:<id>` in ascending numeric chapter ID with non-numeric IDs after them, then the total, or `ALL` for non-Synthesis snapshots. A unit test shuffles the input rows and asserts identical results. Snapshot metadata in the report comes from stored columns only, so repeated reports are byte-identical.

### D12 — Tests and fixtures

- **Synthesis fixture:** `src/test/resources/fixtures/synthesis/base.sql` holds reviewable text, not a binary. It uses the verified declared schema of D4, including the three views. Tests build the database in a `@TempDir` through sqlite-jdbc. It covers:
  - chapters 1 (`Personal`), 2, 3 and 43 (`Old Symptoms`), with one chapter lacking `name_ru`
  - a labeled, unlabeled and whitespace-labeled chain
  - a child inserted before its parent (higher rowid for the parent)
  - two leaves with native ID 42
  - links: a duplicated pair with grades 2 and 3, grade 5, ambiguous and missing references
  - a level mismatch and a chapter mismatch, each with one descendant
  - reference records, including a note whose author code has no `author` record, and an extra non-allowlisted table

  Variants come from small SQL patch scripts: a missing column, an extra column, a changed declared type, a `WITHOUT ROWID` rubric table, a REAL value in `level`, an invalid UTF-8 blob cast to text, and a cycle. The `-wal` case creates an empty sidecar file.
- **JSONL fixtures:** `src/test/resources/fixtures/jsonl/*.jsonl`, one valid tree, one flat file (with labeled and unlabeled rows), a tree whose children precede their parents, and one file per error case. `examples/rubrics.jsonl` is imported as is.
- **Physical versus logical identity:** the Synthesis fixture is built twice, once with `PRAGMA page_size=4096` and once with `page_size=8192` and a different `user_version`. The two files differ in SHA-256 but hold the same rows with the same rowids. Both are imported as dataset `demo`: the test asserts two snapshots with different references and an identical content digest.
- **Golden values:** expected counts and content digests are constants in the tests, and listed in `src/test/resources/fixtures/README.md` with the reason for each value.
- **Unit tests:** `GraphValidator` (including shuffled input and the depth limit), eligibility propagation, `CoverageCalculator`, the `canon-v1` encoder (one test per tag, boundary ambiguity cases, integer versus text native IDs), the digests, the strict decoding and the migration runner (checksum mismatch, unknown version, idempotent reopen).
- **Integration tests (in-process CLI):** every spec scenario, including:
  - crash cleanup: a `STAGING` row inserted directly, plus an orphaned managed temporary file
  - source mutation: an `InputFingerprinter` that returns a different digest after reading, an input replaced by rename during import, a `-wal` sidecar created after reading and before publishing (through a test reader hook), and the same mutations on the `ALREADY_REGISTERED` path (a sidecar beside a registered input, and a fingerprinter whose second full fingerprint differs from the first), each asserting exit 3, empty stdout and an unchanged workspace
  - path safety: symbolic links, hard links, an input inside the workspace and inside `tmp/`, and foreign or symlinked entries in `tmp/`
  - byte-identical coverage output and an unchanged workspace file
- **Concurrency tests (Failsafe, separate processes):** a test-only `WorkspaceLockHolder` main class, launched with the test class path, acquires the lock, stages a `STAGING` row and a managed temporary file, prints `READY` and waits on stdin. While it waits, a second import through `java -jar` must exit 3 and leave the holder's rows and file intact, and `coverage` must still report only published snapshots. After `destroyForcibly()` on the holder (crash), the next import succeeds and removes the abandoned row and file. An in-process test covers two threads, where the second sees the lock as held.
- **`CliJarIT`:** extended with a JSONL import and coverage through `java -jar` with a scrubbed environment and empty-stderr checks. It also confirms that help still creates no files.
- **Opt-in real snapshot:** `SynthesisLocalSnapshotIT` runs under `@EnabledIfSystemProperty(named = "repertory.synthesis.snapshot", matches = ".+")`, and Failsafe forwards that property. It imports into a `@TempDir` workspace and asserts the discovery counts and the verified D4 counts, writing only counts, digests, duration and peak heap to its report. CI never sets the property.
- **ArchUnit:** the existing rules must still pass with the new packages. There is no new rule, because SQL in adapters is allowed and `java.sql` stays banned in the domain.

### D13 — Workspace lock and path safety

**Lock.** Mutating commands (`import` in M1) acquire an exclusive lock with `FileChannel.tryLock()` on `<workspace>/workspace.lock`, which is opened with `CREATE` and `WRITE` and `NOFOLLOW_LINKS`. The lock is non-blocking. If it is held by another process, or by another thread of this JVM (`OverlappingFileLockException`), the command fails at once with `WorkspaceRejected` ("workspace is locked by another process"), exit 3, and changes nothing else. The lock is never taken on `workspace.sqlite`: on POSIX systems, closing any descriptor of a file drops all of a process's locks on it, which would interfere with SQLite's own locks. The lock file is empty, never deleted, and never trusted for content. The operating system releases the lock when the process exits or is killed, so crash recovery needs no stale-lock detection. Reading commands do not take the lock and do not create the lock file. They see only `PUBLISHED` snapshots, which are never modified, and SQLite's own locking keeps each read transaction consistent. Workspaces are supported on local file systems only, because advisory locks on network file systems are unreliable. This is documented.

**Invariant.** `STAGING` rows and managed temporary files are only ever created by the lock holder. So any found by a process that has just acquired the lock belong to a process that no longer runs, and are safe to delete.

**Managed temporary files.** They are created only as `<workspace>/tmp/import-<UUID>.sqlite`, with `CREATE_NEW` and `NOFOLLOW_LINKS`. The `tmp` directory is created by the application with owner-only permissions where POSIX permissions are supported. Cleanup runs only while holding the lock. It lists `tmp/` without recursion and deletes an entry only when its name matches `import-<UUID>.sqlite` exactly and it is a regular file when read without following links. Deletion removes only that directory entry. It never follows links, truncates or writes, so other hard links to the same data remain intact. Every other entry, including symbolic links and directories, is left untouched.

**Path checks.** These run before any mutation (D3 step 1) and again after the lock is acquired (D3 step 3). Each failure is `InvalidRequest`, exit 2:
1. The input exists and its real path is a regular file.
2. The input's real path is not inside the workspace directory's real path, which includes `tmp/`. For a workspace that does not exist yet, the real path of its nearest existing ancestor is used, with the remaining components appended. This catches a workspace that is, or links to, a directory containing the input.
3. The input is not the same file as any existing managed file (`Files.isSameFile`, which compares device and inode and so detects hard links as well as symbolic links).
4. A managed file or `tmp` that exists as a symbolic link makes the workspace unsafe. This is `WorkspaceRejected`, exit 3.

The input is only ever opened with `READ`. No operation creates, renames or deletes anything outside the workspace directory.

**Concurrent source changes.** The input is fingerprinted by SHA-256, size, file key and modification time before reading (D3 step 4). The reader's consumed-bytes digest must equal the first digest, and the full fingerprint and the adapter's stability check are taken again after reading, immediately before publishing (step 8). Any difference, including replacement by rename, which changes the file key, a supplied symbolic link retargeted to another file, which changes the canonical source, or a sidecar that appeared beside the canonical source, rejects the import with exit 3. The import never switches to a new link target: it reads only the canonical source resolved in step 3. The `ALREADY_REGISTERED` path runs the same checks: the stability check around the first fingerprint, then a second full fingerprint and stability check before it reports anything (step 4).

Alternative: a lock row inside `workspace.sqlite` was rejected, because a crashed holder leaves the row behind, and that would need timeouts or PID liveness checks. The operating-system lock is released automatically.

### D14 — Quarantine semantics

Preservation and eligibility are separate concepts. **Preservation** is unconditional: every source record is stored verbatim, whatever anomalies it has. **Eligibility** is derived: each rubric row and each remedy link is `ELIGIBLE` or `QUARANTINED`, with a sorted set of reasons. M1 only computes and reports eligibility. Later milestones SHALL NOT select a `QUARANTINED` row or link for automated processing (memory reuse, planning, translation or export of a derived value) unless they define an explicit override. No anomaly causes a value to be repaired, inferred or dropped.

| Anomaly | Derived path | Remedy-link resolution | Coverage | Eligibility |
|---|---|---|---|---|
| `MISSING_PARENT`, `AMBIGUOUS_PARENT`, `PARENT_OUT_OF_SCOPE` | the row and all its descendants are `UNRESOLVED`, with the nearest reason; no digest | links to the row still resolve | label counted; path counted as unresolved, never complete | row quarantined with that reason; descendants with `ANCESTOR_QUARANTINED` |
| `LEVEL_MISMATCH` | the edge stays resolved and the path stays `RESOLVED`; depth comes from the ancestry, never from `level`; the stored `level` is unchanged | unaffected | counted normally | row quarantined with `LEVEL_MISMATCH`; descendants with `ANCESTOR_QUARANTINED` |
| `CHAPTER_MISMATCH` | as for `LEVEL_MISMATCH`; the row's scope comes from its own `chapter_id`, never from its parent's | unaffected | counted in its own scope | row quarantined with `CHAPTER_MISMATCH`; descendants with `ANCESTOR_QUARANTINED` |
| `DUPLICATE_NATIVE_ID` | each duplicate row resolves its own parent and gets its own path; a row naming the shared ID as parent gets `AMBIGUOUS_PARENT` | a link naming the shared ID is `AMBIGUOUS` and attached to no row | each row counted once, by row key | every duplicate row quarantined with `DUPLICATE_NATIVE_ID` |
| `AMBIGUOUS_REFERENCE`, `MISSING_REFERENCE` | none | `AMBIGUOUS` or `MISSING`, no row key | not counted as a remedy link of any row | link quarantined with that reason |
| `GRADE_OUT_OF_RANGE` | none | resolves normally; the grade is unchanged | not counted as a remedy link | link quarantined with `GRADE_OUT_OF_RANGE` |

Eligibility propagates downward along resolved edges only, in the topological order of D8, so a quarantined ancestor quarantines its whole subtree. A link's eligibility depends only on its own reasons. Coverage counts eligible resolved links for "rows with remedy links" and reports quarantined rows per scope, so the baseline stays comparable with discovery. In the inspected snapshot exactly two rows (the duplicated native ID, both in the main scope) and one link are quarantined.

Alternative: excluding quarantined rows from label and path coverage was rejected. Coverage measures what the source supplies, and hiding rows would make it disagree with discovery. The separate quarantine count gives the same information without changing the basis.

## Risks / Trade-offs

- [A future source edition changes the schema.] → The verified contract fails loudly as schema drift, including on declared types and storage classes. A contract update bumps the adapter version, so the file becomes a new snapshot.
- [Coverage definitions differ slightly from discovery's, for example in what counts as whitespace.] → The opt-in real-snapshot test compares with the discovery counts. Any difference is investigated and documented, not silently matched. A naive native-ID self-join gives 97,991 complete paths instead of 97,989 because of the duplicated ID, which the row-key-based calculation avoids.
- [A large import (about 2M rows) is slow or the workspace grows large.] → Prepared-statement batches of 5,000 rows, with indexes created in V001 before the load (simplicity over peak speed). The temporary copy is deleted after import. Real-data timing and peak heap are recorded once in the apply evidence and not asserted in CI.
- [Advisory file locks are unreliable on network file systems.] → Local file systems only, documented. The lock is a safeguard against accidental concurrent runs, not a multi-host protocol.
- [The native library is extracted to the temp directory, and a native-access warning appears on some JDK builds.] → D9 manifest and argLine settings, verified by the empty-stderr JAR tests on Linux and macOS CI.
- [Physical row keys (`r<rowid>`) are meaningless across snapshots, and an implicit rowid can change after `VACUUM` in the source tool.] → This is accepted by ADR-003 and `docs/database-schema.md`. Cross-snapshot matching uses native ID and path digest in later milestones and never the row key.
- [Jackson 3 transitive convergence fails.] → Pin `jackson-annotations` explicitly in `dependencyManagement`. The enforcer catches drift.
- [Storing `raw_json` duplicates data.] → It is accepted so that storage classes and all columns of the reference tables are preserved verbatim, which is the import's core guarantee.

## Migration Plan

There are no existing workspaces. V001 creates the schema on first import. Rollback means deleting the workspace directory, and source files are never touched. Future migrations are appended as V002 and later, and already applied scripts are never edited, which the checksum check enforces.

## Open Questions

- The write batch size, 5,000 here, may be tuned after the timing measurement on real data. It does not affect any behavior or spec.
