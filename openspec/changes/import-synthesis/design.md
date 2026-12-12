# Design

## Context

M0 delivered a Picocli root command with no subcommands. It also delivered a protected stderr channel (`RedactingWriter`), exit codes 0, 1 and 2, ArchUnit rules covering package placement, inward dependencies, independent adapters, network APIs only in `adapter.out` and a framework-free domain, and a shaded executable JAR tested by `CliJarIT` with empty-stderr assertions. The empty layer packages `domain`, `application`, `adapter.in.cli` and `adapter.out` exist. JDBC and Jackson are not yet dependencies.

M1 constraints come from ADR-001 (JDBC repositories, explicit transactions, plain constructors), ADR-002 (stable read-only snapshots with checksums), ADR-003 (snapshot-scoped row keys, native IDs preserved, quarantined joins), `docs/database-schema.md` (M1 table group and invariants) and `docs/discovery/synthesis.md`. Discovery found 248,583 rubrics, 1,787,993 remedy links, depth 12 and one duplicated native ID. For motivation and scope see `proposal.md`. Requirements are in the delta specs.

## Goals / Non-Goals

**Goals:**
- One import pipeline that is the same for every adapter: fingerprint, read, stage, validate, derive paths, re-fingerprint, publish. Adapters differ only in how they read.
- Write in bounded batches, with no long transaction, while a snapshot stays invisible until published.
- Deterministic content digests that make fixture tests reproducible regardless of SQLite file bytes.
- Coverage computed from stored data, never from source views that substitute English for missing Russian labels.

**Non-Goals:**
- Fast incremental re-import or diffing between snapshots. A changed file is simply a new snapshot.
- Amending rights or metadata after registration (M2).
- Resolving `see_also`, notes or images to rubrics. They are stored verbatim only.
- Any concurrency. Import is single-threaded and runs one writer.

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
| domain | `domain.source` | value records `DatasetId`, `SnapshotRef`, `RowKey`, `NativeId`, `StructureKind`, `RightsDecision`, `Rights`, `SourceRubric`, `SuppliedLocalization`, `RemedyLink`, `ReferenceRecord`, `ChapterRecord` |
| domain | `domain.source.graph` | `GraphValidator`, `ValidationResult`, `Anomaly`, `AnomalyType`, `RubricPath`, `PathDigest` |
| domain | `domain.coverage` | `CoverageCalculator`, `ScopeCoverage`, `Scope`, `Text` (blank test, code-point count) |
| application | `application.importing` | `ImportSnapshotService`; ports `SourceReader`, `SourceReaders` (lookup by adapter ID), `SnapshotStore`, `InputFingerprinter` (default SHA-256 implementation over `java.nio`); typed failures `InputRejected`, `WorkspaceRejected`, `InvalidRequest` |
| application | `application.coverage` | `CoverageService`; port `SnapshotQueries` |
| adapter.in | `adapter.in.source` (shared strict UTF-8 helpers), `.synthesis`, `.jsonl` | `SourceReader` implementations |
| adapter.in | `adapter.in.cli` | `ImportCommand`, `CoverageCommand`, text and JSON renderers |
| adapter.out | `adapter.out.sqlite` | `SqliteWorkspace` (open, pragmas, migrations), `SqliteSnapshotStore`, `SqliteSnapshotQueries` |
| bootstrap | `bootstrap` | wiring through a Picocli `IFactory` that builds commands with their services |

Source readers go in `adapter.in.source`, as named in `docs/architecture.md`, because source data flows into the system. They implement an application port, so the dependency still points inward and the existing ArchUnit rules accept it. `synthesis` and `jsonl` are sub-packages of one adapter slice (`adapter.in.source`), so they may share the strict-decoding helper. The CLI slice never references them. Bootstrap wires them.

Alternative: putting readers in `adapter.out` (classic "driven adapter") would contradict the documented package list for no practical benefit.

### D3 — Import pipeline

`ImportSnapshotService.importSnapshot(request)`:
1. Validate the request: dataset ID pattern, rights syntax, input exists, and the workspace path does not resolve to the input (`Files.isSameFile` and real paths). Failures map to exit code 2.
2. Open the workspace (D5). Remove any `STAGING` snapshots left by crashed runs, in batched deletes.
3. Fingerprint the input (SHA-256 and size), then look up the identity `(dataset, sha256, adapterId, adapterVersion)`. If it is already published, compare the metadata options: equal means report `ALREADY_REGISTERED` and exit 0, different means exit 2.
4. Insert a `STAGING` snapshot row, then stream the reader's records into the store in batches of 5,000 rows. Each batch is one transaction. Meanwhile keep only the light graph nodes in memory: row key, native ID, parent native ID, level and chapter, about 250k entries for Synthesis. Remedy links and reference records are streamed straight through, and link resolution waits until the graph is known.
5. Run `GraphValidator` on the nodes. A hard error leads to the cleanup in step 8. Otherwise write the derived paths, the link resolutions and the anomalies in batches.
6. Re-fingerprint the input. A different digest is the hard error "source changed during import".
7. Compute the content digest (D7), then publish in one short transaction: set status `PUBLISHED`, the counts and the digest.
8. On any hard error, delete the staged rows in batches, then the snapshot row, and rethrow `InputRejected`, which maps to exit code 3.

`SourceReader` yields a typed stream of `SourceItem`s (`Chapter`, `Rubric`, `RemedyLinkRow`, `Reference`) and reports adapter metadata: ID, version, structure kind, source language and schema fingerprint. Readers throw `InputRejected` with a diagnostic that identifies the record by line, row key or native ID, never by label text.

### D4 — Synthesis reading through a private copy

The adapter never lets SQLite open the user's file:
- It rejects the input if `<file>-wal` or `<file>-journal` exists, because the committed content may not be in the main file alone.
- It copies the input byte by byte into `<workspace>/tmp/<random>.sqlite` while hashing. The copy's digest must equal the step 3 digest.
- It opens the copy with `jdbc:sqlite:file:<copy>?mode=ro&immutable=1` and `PRAGMA query_only=ON`, then runs `PRAGMA encoding` (must be `UTF-8`) and `PRAGMA quick_check` (must be `ok`).
- It deletes the copy in a `finally` block. A copy left by a crash is removed at the next workspace open.

This rules out sidecar creation, locking and accidental writes by SQLite on the original, including for a WAL-mode database file, whose read-only open would otherwise need a `-shm` file. Step 6 still re-hashes the original, to detect a concurrent change.

Alternative: opening the original with `mode=ro` was rejected, because it can create `-shm` files for WAL-mode databases, and it couples correctness to locking semantics on a file we do not own. The cost of the copy is temporary disk space of one input size, which is acceptable for a local single-user tool.

**Schema contract (assumed, to be confirmed in task group 0).** Column sets must match exactly, in any order. Only `rubric` is confirmed by discovery.

| Table | Columns | Status |
|---|---|---|
| `rubric` | `id, parent_id, chapter_id, level, text, text_ru, comment_ru, text_ru_source, n_children, n_remedies, see_also` | confirmed by discovery; must be a rowid table |
| `rubric_remedy` | `rubric_id, remedy_id, grade, author_code, flags` | `author_code` and `flags` confirmed; others assumed |
| `chapter` | `id` plus display-name columns | names assumed |
| `remedy`, `author`, `note`, `rubric_image` | full column lists captured into the contract at confirmation | stored verbatim as JSON per record |

The contract is one immutable value in `adapter.in.source.synthesis`. Its canonical form is the schema fingerprint stored with the snapshot. The adapter version starts at `1`. Any later contract change bumps it, so the same file then becomes a new snapshot instead of being reinterpreted silently.

Values are read with `typeof(col)` and, for text, as `CAST(col AS BLOB)`, decoded with a `CharsetDecoder` set to `REPORT` (invalid UTF-8 is a hard error). Integers keep their integer form. Each rubric's full typed record is also stored as `raw_json`, so the original storage class survives. The row key is `r<rowid>`, and rows are read `ORDER BY rowid`, which is their physical order. `rubric_remedy` is read `ORDER BY rowid`, with `source_position` = rowid. A rubric's scope is `MAIN` when its `chapter_id` is an integer from 2 to 42, and `CHAPTER:<id>` otherwise.

### D5 — Workspace store

- **Location:** `<workspace>/workspace.sqlite`.
- **Connection settings:** `PRAGMA foreign_keys=ON`, `busy_timeout=5000`, `journal_mode=DELETE` and `synchronous=FULL`. The rollback journal leaves no persistent sidecars, and a reading command (`coverage`) opens with `mode=ro`, so it never changes the database bytes, as the cli-contract scenario requires.
- **Opening without creating:** a non-creating open checks that the file exists first, so a missing workspace gives exit 3 and creates nothing.

**Migrations.** The scripts are `db/migration/V<NNN>__<name>.sql` resources, listed in a bundled index file so they can be found without scanning the class path. `schema_migration(version, name, sha256, applied_at)` records each one. On open, the runner checks every recorded row against the bundled scripts: an unknown version or a checksum mismatch is `WorkspaceRejected`, which maps to exit 3, before any write. Pending scripts are then applied, each in its own transaction. Read-only commands refuse a workspace with pending migrations instead of migrating it, and tell the user to run an import.

**V001 tables** (the M1 group of `docs/database-schema.md`, plus what the specs need):

| Table | Key | Notes |
|---|---|---|
| `dataset` | `dataset_id` | |
| `dataset_snapshot` | `snapshot_id` (integer) | unique `snapshot_ref`; unique `(dataset_id, input_sha256, adapter_id, adapter_version)`; metadata, three rights columns with CHECK constraints, `status` CHECK in (`STAGING`, `PUBLISHED`), counts, `content_digest` |
| `source_chapter` | `(snapshot_id, source_position)` | native ID, display names as JSON, scope |
| `source_rubric` | `(snapshot_id, row_key)` | index `(snapshot_id, native_id)`; `source_position`, `parent_native_id`, `chapter_native_id`, `level`, `ordinal`, `source_text`, `supplied_ru`, `supplied_comment_ru`, `supplied_ru_source`, `raw_json`, `scope` |
| `rubric_path` | `(snapshot_id, row_key)` | `kind` (`RESOLVED`, `UNRESOLVED`, `FLAT`), `parent_row_key`, `depth`, `ancestors_json`, `path_digest`, `unresolved_reason`. A composite FK `(snapshot_id, parent_row_key)` to `source_rubric` enforces that parents stay inside the snapshot. |
| `source_remedy_link` | `(snapshot_id, source_position)` | `rubric_native_id`, `remedy_native_id`, `grade`, `author_code`, `flags`, `raw_json`, `resolved_row_key` (composite FK), `resolution` (`RESOLVED`, `AMBIGUOUS`, `MISSING`) |
| `source_reference_record` | `(snapshot_id, table_name, source_position)` | `record_json` |
| `import_anomaly` | `(snapshot_id, seq)` | `type`, `row_keys_json`, `native_id`, `line`, `detail` (never label text) |

Supplied values live in `source_rubric` columns rather than in a translation table. They are source facts, and the M4–M5 candidate tables will reference them as `IMPORTED` evidence. No `ON DELETE CASCADE`: cleanup deletes explicitly in batches, so the transactions stay short.

Alternative: WAL journal mode would give better write throughput, but readers would need a writable `-shm`. Rollback journal mode is fast enough for a single writer.

### D6 — JSONL reading

The adapter reads the file as bytes and splits on `\n`, with a trailing `\r` stripped, so that it controls line numbers. It decodes each line strictly as UTF-8 and rejects a BOM at offset 0. A single final newline is allowed, and any other empty line is a hard error. Each line is parsed by a Jackson 3 `JsonParser` with `STRICT_DUPLICATE_DETECTION`, read into a `JsonNode`, and validated against an explicit field table: name, required, and allowed JSON types. Unknown fields are errors. Strings are scanned for unpaired surrogates. `metadata` is stored as compact JSON, preserving key order. Records of other datasets are validated for syntax, counted, and kept only in a `Set<NativeId>` used for `PARENT_OUT_OF_SCOPE` detection. The row key is the record's `rowKey`. The source position is the line number. `ordinal` is kept when given. The schema fingerprint is the fingerprint of the field table. The adapter version is `1`.

### D7 — Digests

All digests are SHA-256, written as lowercase hex.
- **Input digest:** over the raw file bytes.
- **Path digest:** over the sequence, from the root to the row, of `len(nativeId) ‖ nativeId ‖ len(text) ‖ text`, with UTF-8 bytes and 4-byte big-endian lengths. The length prefixes avoid separator ambiguity.
- **Content digest:** over a canonical stream of every stored item of the snapshot (chapters, rubrics, paths, links, references, anomalies) in source order, each encoded with the same length-prefixed scheme. It is independent of SQLite file layout and library version. That makes "stable hashes on fixtures" testable even though the Synthesis fixture database is generated at test time.
- **Schema fingerprint:** over the canonical contract text, with tables in name order and columns in name order with their declared types.

### D8 — Graph validation

The validation is pure domain code:
1. Index native ID to the list of row keys, and fail on a duplicate row key.
2. Resolve each parent within the dataset: zero, one or several matches, plus an out-of-scope check against the foreign-ID set.
3. Detect cycles with an iterative three-color walk over the resolved links. It is not recursive, so deep inputs cannot overflow the stack, and it reports the cycle members.
4. Check level and chapter consistency against the resolved parent.
5. Compute paths top-down with memoization. An unresolved ancestor marks the whole subtree `UNRESOLVED`, carrying the nearest reason.

Remedy links are then resolved through the same native ID index. Everything is O(n) in rows plus links. Anomalies are emitted in source order of their first row, so the anomaly sequence is deterministic.

### D9 — Native access for SQLite JDBC

sqlite-jdbc loads a JNI library through `System.load`. On JDK 24 and later this prints a restricted-method warning to stderr unless native access is enabled. That would break the empty-stderr contract checked by `CliJarIT`. The fix:
- add `Enable-Native-Access: ALL-UNNAMED` to the shaded JAR manifest
- add `--enable-native-access=ALL-UNNAMED` to the Surefire and Failsafe `argLine`
- load the driver lazily, only in commands that open a database, so that `--help` and `--version` stay unaffected and create no files (offline startup)

The library is extracted to `java.io.tmpdir`, as the driver does by default. This is documented. Apply must verify the absence of the warning on both CI platforms through the existing JAR tests.

### D10 — CLI mapping and output

`import` and `coverage` are Picocli subcommands of `RepertoryCommand`, with options as in the cli-contract delta. Typed application failures are mapped by an `IExitCodeExceptionMapper` together with a small handler: `InvalidRequest` gives exit 2, and `InputRejected` and `WorkspaceRejected` give exit 3. Each writes its safe message, which by construction holds no label text or secrets, as one line through the existing redacting stderr channel. Any other throwable still goes to `InternalErrorReporter`, giving exit 1.

`ExitCodes` gains `DATA_REJECTED = 3`, and the README exit-code table is updated.

JSON output is rendered by Jackson from renderer-local records with explicit property order. Text output is a fixed-format table. stdout receives only the result, and nothing else is printed during import, so there are no progress lines.

### D11 — Coverage computation

`SnapshotQueries` streams the rows of one published snapshot, in source order, as `(row_key, scope, parent_row_key, path kind, supplied label is blank, source code points, has resolved remedy link)`. `CoverageCalculator` computes `complete(row) = labeled(row) && kind == RESOLVED && (root || complete(parent))` in one pass in topological order, which follows from depth ordering in the path table. It aggregates by scope: `MAIN` first, then `CHAPTER:<id>` in ascending numeric chapter ID with non-numeric IDs after them, then the total, or `ALL` for non-Synthesis snapshots. "Blank" means the value is null or every code point is Unicode `White_Space`. Snapshot metadata in the report comes from stored columns only, so repeated reports are byte-identical.

### D12 — Tests and fixtures

- **Synthesis fixture:** `src/test/resources/fixtures/synthesis/base.sql` holds reviewable text, not a binary. Tests build the database in a `@TempDir` through sqlite-jdbc. It covers:
  - chapters 1 (`Old Symptoms`), 2, 3 and 43 (`Personal`)
  - a labeled, unlabeled and whitespace-labeled chain
  - two leaves with native ID 42
  - links: a duplicated pair with grades 2 and 3, grade 5, ambiguous and missing references
  - reference records, and an extra non-allowlisted table

  Variants come from small SQL patch scripts: a missing column, an extra column, an invalid UTF-8 blob cast to text, and a cycle. The `-wal` case creates an empty sidecar file.
- **JSONL fixtures:** `src/test/resources/fixtures/jsonl/*.jsonl`, one valid tree, one flat file and one file per error case. `examples/rubrics.jsonl` is imported as is.
- **Golden values:** expected counts and content digests are constants in the tests, and listed in `src/test/resources/fixtures/README.md` with the reason for each value.
- **Unit tests:** `GraphValidator`, `CoverageCalculator`, the digests, the strict decoding and the migration runner (checksum mismatch, unknown version, idempotent reopen).
- **Integration tests (in-process CLI):** every spec scenario, including:
  - crash cleanup: a `STAGING` row inserted directly
  - source mutation: an `InputFingerprinter` that returns a different digest after reading
  - aliasing through a symbolic link
  - byte-identical coverage output and an unchanged workspace file
- **`CliJarIT`:** extended with a JSONL import and coverage through `java -jar` with a scrubbed environment and empty-stderr checks. It also confirms that help still creates no files.
- **Opt-in real snapshot:** `SynthesisLocalSnapshotIT` runs under `@EnabledIfSystemProperty(named = "repertory.synthesis.snapshot", matches = ".+")`, and Failsafe forwards that property. It imports into a `@TempDir` workspace and asserts the discovery counts, writing only counts and digests to its report. CI never sets the property.
- **ArchUnit:** the existing rules must still pass with the new packages. There is no new rule, because SQL in adapters is allowed and `java.sql` stays banned in the domain.

## Risks / Trade-offs

- [The assumed Synthesis column names are wrong.] → Task group 0 confirms them from a schema-only dump before any adapter code. The contract is one value, and a mismatch fails loudly as schema drift instead of misreading data.
- [Coverage definitions differ slightly from discovery's, for example in what counts as whitespace.] → The opt-in real-snapshot test compares with the discovery counts. Any difference is investigated and documented, not silently matched.
- [A large import (about 2M rows) is slow or the workspace grows large.] → Prepared-statement batches of 5,000 rows, with indexes created in V001 before the load (simplicity over peak speed). The temporary copy is deleted after import. Real-data timing is recorded once in the apply evidence and not asserted in CI.
- [The native library is extracted to the temp directory, and a native-access warning appears on some JDK builds.] → D9 manifest and argLine settings, verified by the empty-stderr JAR tests on Linux and macOS CI.
- [Physical row keys (`r<rowid>`) are meaningless across snapshots.] → This is accepted by ADR-003 and `docs/database-schema.md`. Cross-snapshot matching uses native ID and path digest in later milestones and never the row key.
- [Jackson 3 transitive convergence fails.] → Pin `jackson-annotations` explicitly in `dependencyManagement`. The enforcer catches drift.
- [Storing `raw_json` duplicates data.] → It is accepted so that storage classes and unknown columns of the reference tables are preserved verbatim, which is the import's core guarantee.

## Migration Plan

There are no existing workspaces. V001 creates the schema on first import. Rollback means deleting the workspace directory, and source files are never touched. Future migrations are appended as V002 and later, and already applied scripts are never edited, which the checksum check enforces.

## Open Questions

- The write batch size, 5,000 here, may be tuned after the timing measurement on real data. It does not affect any behavior or spec.
