# Dataset contracts

Discovery is complete. These counts describe the inspected files only. On registration record the source digest, adapter version, edition if known, encoding, license evidence and distinct decisions for external processing, reuse across datasets and redistribution. Default unknown rights to local-only analysis without cross-source reuse.

| Source | Model | Default | Evidence |
|---|---|---|---|
| Synthesis EN with supplied RU | EXPLICIT_PARENT | Fill gaps in chapters 2–42 | [Synthesis](discovery/synthesis.md) |
| Publicum EN and Kent DE | FLAT_PATH | Full paths, separate source scopes | [OOREP](discovery/oorep.md) |
| Boericke EN | Section prose | Deferred | [OOREP](discovery/oorep.md) |

Use stable read-only snapshots, isolated workspace storage and allowlisted tables. Fail on schema drift, invalid encoding or unexpected mutation. Record anomalies without silently merging rows. Keep original Unicode and ordering metadata. Derived sorting must be explicit. Test with synthetic fixtures only. Do not copy account or case content.

## Adapter contracts (M1)

Both adapters produce a snapshot of source rubrics in source order. Each rubric has a row key, unique within the snapshot, and a native ID kept as a typed value and never used as a key. Supplied Russian values are stored verbatim and separately from the source text, as imported values with no claim of review.

### Synthesis SQLite (`--adapter synthesis`, version 1)

- **Reading.** SQLite never opens the input. A `-wal`, `-shm` or `-journal` file beside it rejects the import. A symbolic link is resolved once to the real file, sidecars are looked for beside that file, and a link retargeted during the import is a changed source. The sidecar check runs before and after the input digest is taken, after reading, and before an already registered snapshot is reported. The adapter copies the input into the workspace `tmp/` while hashing it, opens the copy with `mode=ro&immutable=1` and `query_only`, and deletes it afterwards. The encoding must be UTF-8 and `PRAGMA quick_check` must return `ok`. The input's digest, size, file identity and modification time must not change during the import.
- **Schema contract.** Exactly these tables and columns, with these declared types and keys; column order is not compared. Every table must be a rowid table. Other tables, views and indexes are never read.

| Table | Columns (declared type) | Allowed storage classes |
|---|---|---|
| `chapter` | `id integer primary key`, `name text`, `name_ru text` | `id` integer; `name` text; `name_ru` text or null |
| `rubric` | `id int`, `parent_id int`, `chapter_id int`, `level int`, `text text`, `see_also text`, `n_remedies int`, `n_children int`, `text_ru text`, `comment_ru text`, `text_ru_source text` | `parent_id` integer or null; `text` text; `see_also`, `text_ru`, `comment_ru`, `text_ru_source` text or null; others integer |
| `rubric_remedy` | `rubric_id int`, `remedy_code int`, `grade int`, `author_code int`, `flags int` | integer |
| `remedy` | `code integer primary key`, `abbreviation text`, `full_name text`, `name_source text` | `code` integer; others text or null |
| `author` | `code integer primary key`, `tag text`, `name_source text` | `code` integer; others text or null |
| `note` | `rubric_id int`, `remedy_code int`, `grade int`, `author_code int`, `type int`, `text text` | `remedy_code`, `grade`, `author_code` integer or null; `rubric_id`, `type` integer; `text` text |
| `rubric_image` | `rubric_id int`, `file text` | `rubric_id` integer; `file` text |

  A missing table or column, an extra column, a generated or hidden column (checked with `pragma_table_xinfo`), a changed declared type or key, a `WITHOUT ROWID` table, another storage class or invalid UTF-8 is a hard error naming the table, column and rowid, never the value.
- **Rows.** Tables are read in rowid order. A rubric's row key is `r<rowid>` and its source position is the rowid. `parent_id IS NULL` marks a root; any other value, including 0, is resolved as a native ID. Chapters 2–42 form the `MAIN` scope; every other chapter is its own scope `CHAPTER:<id>`, by the rubric's own `chapter_id`. `see_also` is kept and not resolved.
- **Links and references.** Every `rubric_remedy` row is kept in order, including identical rows, and attached by `rubric_id` to the matching native ID. `remedy`, `author`, `note` and `rubric_image` records are kept verbatim as reference records; their references are not resolved in M1 and never count as labels.

### Strict JSONL (`--adapter jsonl`, version 1)

- **Reading.** UTF-8 bytes, one JSON object per line, split on `\n` with a trailing `\r` removed. A byte order mark, invalid UTF-8, an unpaired surrogate, a blank line (other than one final newline), a duplicate key, trailing tokens, an unknown field or a wrong value type is a hard error naming the line and field.
- **Record contract.**

| Field | Required | Type |
|---|---|---|
| `datasetId`, `rowKey`, `structure`, `sourceLanguage`, `sourceText` | yes | string |
| `rubricId` | yes | string or integer |
| `parentId`, `chapterId` | no | string, integer or null |
| `ordinal`, `level` | no | integer or null |
| `textRu`, `commentRu`, `textRuSource` | no | string or null |
| `metadata` | no | object or null, stored as compact JSON with key order kept and numbers exact (decimal value and scale, never rounded to `double`) |

- **Rows.** Only records whose `datasetId` equals `--dataset` are imported; others pass the same record-level validation (including `structure` and the `FLAT_PATH` rule), are counted and are used only to detect `PARENT_OUT_OF_SCOPE`. The row key is `rowKey` and must be unique; the source position is the line number. `structure` (`EXPLICIT_PARENT` or `FLAT_PATH`) and `sourceLanguage` must be the same for every record of the dataset. A root has a null or absent `parentId`. In a `FLAT_PATH` dataset `parentId` and `level` must be null or absent, and each row's text is a complete path that is never split. There is one scope, `ALL`. A file with no records for the dataset is rejected.

### OOREP SQLite (`--adapter oorep`, version 1, M9)

- **Reading.** The same handling as Synthesis: sidecar checks, a hashed private copy opened read-only and immutable, and stability rechecks. SQL from the source is never executed. Only `metadata`, `info`, `rubric`, `rubricremedy` and `remedy` are queried. FTS5, materia medica and statistics tables are ignored. The contract `oorep-schema-v1` (column types, rowid tables and `metadata.schema_version` `1`) is in the [import-oorep design](../openspec/changes/archive/2026-12-15-import-oorep/design.md); any drift is a hard error.
- **Selection.** `--dataset` must equal exactly one `info.abbrev`, for example `publicum`. Its `languag` (`en` or `de`) becomes the source language. Rows of other repertories are not imported. Every snapshot reference therefore starts with the abbrev, and together with `nativeId` it gives consumers the `(abbrev, id)` key.
- **Rows.** Each selected rubric becomes one `FLAT_PATH` row in scope `ALL`, in rowid order. The row key is `r<rowid>` and the native ID is the typed `id` (zero kept). The chapter ID is the native `chapterid` (`-1` kept), so `plan create --chapter <id>` selects a chapter. The source text is `fullpath`, verbatim and never split. A blank path is a hard error. Repeated native IDs are quarantined as `DUPLICATE_NATIVE_ID`.
- **Links and references.** Every `rubricremedy` row of the repertory is kept, including identical repeats. `weight` is the grade. A link to a missing rubric is a quarantined `MISSING_REFERENCE`. Every `remedy` and `metadata` row and the selected `info` row are kept verbatim as references and never translated.
- **Rights.** The GPL v3 text in `info.license` is kept as a reference only. External processing, reuse and redistribution remain explicit `--rights` decisions.
- **Verified sources.** Publicum, through the opt-in check below. Kent DE and Boericke need separate owner approval.
- **Pin the source.** A snapshot is identified by the input file's SHA-256, and run results are not carried over to a new snapshot. Rebuilding the projection, even for unrelated tables, therefore produces a new snapshot whose rows are planned again. Import only from a byte-exact, read-only copy kept outside the application that regenerates the projection, named by its digest, and never from that application's working copy.

### Graph checks and quarantine

- **Hard errors** reject the import with exit code 3 and publish nothing: a duplicate row key, a cycle in parent links (naming its row keys), or a path deeper than 256 rows.
- **Anomalies** keep every row and are recorded with the row keys and source position involved: `DUPLICATE_NATIVE_ID`, `MISSING_PARENT`, `AMBIGUOUS_PARENT`, `PARENT_OUT_OF_SCOPE`, `LEVEL_MISMATCH`, `CHAPTER_MISMATCH`, and for links `AMBIGUOUS_REFERENCE`, `MISSING_REFERENCE` and `GRADE_OUT_OF_RANGE` (grades outside 1–4).
- **Paths.** Rows are ordered topologically, independent of source order. A row with a missing, ambiguous or out-of-scope parent, and its descendants, get an `UNRESOLVED` path. Level and chapter mismatches keep the path resolved; depth comes from the ancestry, never from `level`.
- **Eligibility.** Every row and link is `ELIGIBLE` or `QUARANTINED`. A row with an anomaly is quarantined with that reason, and its descendants with `ANCESTOR_QUARANTINED`; a link is quarantined by its own anomaly only. Nothing is repaired, inferred or dropped. Later milestones must not process quarantined rows or links automatically without an explicit override.

### Digests

- **Snapshot reference** `<dataset>:<adapter>:<adapter-version>:<sha256>`, with the full digest of the input bytes.
- **Content digest** (`canon-v1`): a typed, length-prefixed SHA-256 encoding of a header (dataset, adapter and version, structure kind, source language, schema fingerprint) and the chapters, rubrics, paths, links, references and anomalies in source order. It excludes the input digest, file name, size, rights, edition, license evidence and import time, so two files with the same contracted content have the same content digest.
- **Path digest** (`repertory-path-v1`): over the typed native ID and source text of every row from the root to the row.
- **Schema fingerprint:** over the contract tables (Synthesis, `synthesis-schema-v1`) or the record-contract fields (JSONL, `jsonl-record-v1`).

## Optional real OOREP snapshot check

A developer with a local OOREP SQLite projection can confirm the Publicum counts from [the discovery notes](discovery/oorep.md). The check prints counts, digests and duration only, and it deletes its temporary workspace:

```sh
./mvnw -B verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test=OorepLocalSnapshotIT -Drepertory.oorep.snapshot=/absolute/path/to/repertory.sqlite
```

Without the property it is skipped. Never commit the projection, its rows or a workspace.

## Optional real Synthesis snapshot check

Default builds and CI use synthetic fixtures only. A developer who holds a licensed local Synthesis SQLite file
can run the opt-in check, which imports it into a temporary workspace outside the repository and compares the
counts with [the discovery notes](discovery/synthesis.md):

```sh
./mvnw -B verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test=SynthesisLocalSnapshotIT -Drepertory.synthesis.snapshot=/absolute/path/to/synthesis.sqlite
```

The original file is never opened by SQLite; the adapter reads a private copy. The check prints only counts,
digests, duration and peak heap, and it deletes its workspace afterwards. Without the property, `./mvnw verify`
reports `SynthesisLocalSnapshotIT` as skipped. Never commit the database, its record contents or a workspace.
