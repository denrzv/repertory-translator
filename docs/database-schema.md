# Logical SQLite workspace

The following groups guide migrations at their owning milestones. Introduce only tables required by an approved change. Keep source files read-only, enable foreign keys on workspace connections and serialize short writes.

| Stage | Tables | Identity and invariants |
|---|---|---|
| M1 | dataset, dataset_snapshot, source_rubric, rubric_path | Unique source + digest + adapter version. Primary key (snapshot_id, row_key). Index native_id separately. Parent keys stay inside a snapshot. |
| M2 | translation_memory, memory_evidence, glossary, glossary_entry | Scoped language and context keys. Deduplicate evidence by origin, snapshot, source row and version. Keep conflicts. |
| M3 | translation_unit, translation_plan, plan_item | Bind ordered plan items to immutable input, context and policy hashes. |
| M4–5 | translation_candidate, active_translation, request_cache | Immutable revisions. One active candidate per source key and target. Enforce candidate ownership. |
| M5 | translation_run, work_item, translation_attempt, usage_event, budget_reservation | Unique run/item and attempt sequence. Record unknown dispatch outcomes. Use exact monetary units and currency. |
| M6 | quality_finding | Retain rule version, candidate or source key, severity and resolution history. |

A physical rowid disambiguates rows only inside an identical inspected Synthesis file. Reject ambiguous ID-only selection. Do not build an ownership key from rowid across versions. For OOREP scope IDs by abbrev. Validate explicit parents after staging and before scheduling. Roll back incomplete imports.

## M1 tables as delivered

Migration `V001__source_import.sql` (applied by `MigrationRunner`, recorded in `schema_migration(version, name, sha256, applied_at)`) creates the following tables. Native-ID columns have no declared type, so SQLite keeps each value's storage class (INTEGER or TEXT) as read. Every connection enables foreign keys; there is no `ON DELETE CASCADE`, and cleanup deletes explicitly in short batches.

| Table | Key | Contents and invariants |
|---|---|---|
| `dataset` | `dataset_id` | One row per dataset ID. |
| `dataset_snapshot` | `snapshot_id` | Unique `snapshot_ref` and unique `(dataset_id, input_sha256, adapter_id, adapter_version)`. Input digest, size and file name (never the directory), adapter, structure kind, source language, schema fingerprint, edition, license evidence, three rights columns (`PERMITTED`, `DENIED`, `UNKNOWN`), `status` (`STAGING` or `PUBLISHED`), UTC import time, counts, `content_digest` and `content_digest_version` (`canon-v1`). A published row must have its structure, language, fingerprint, digest and counts. Reads see only `PUBLISHED` rows. |
| `source_chapter` | `(snapshot_id, source_position)` | Native ID, name, supplied Russian name, scope, `raw_json`. |
| `source_rubric` | `(snapshot_id, row_key)` | Unique `(snapshot_id, source_position)`; index `(snapshot_id, native_id)`. Native, parent and chapter IDs, `level`, `ordinal`, `source_text`, `supplied_ru`, `supplied_comment_ru`, `supplied_ru_source`, scope, `raw_json`. |
| `rubric_path` | `(snapshot_id, row_key)` | `kind` (`RESOLVED`, `UNRESOLVED`, `FLAT`), `parent_row_key`, `depth` (0–255), `ancestors_json`, `path_digest`, `unresolved_reason`, `eligibility` (`ELIGIBLE`, `QUARANTINED`), `quarantine_reasons_json`. Composite foreign keys keep the row and its parent inside the same snapshot. A `RESOLVED` path has a depth and digest; only an `UNRESOLVED` one has a reason. |
| `source_remedy_link` | `(snapshot_id, source_position)` | Rubric and remedy native IDs, `grade`, `author_code`, `flags`, `raw_json`, `resolution` (`RESOLVED`, `AMBIGUOUS`, `MISSING`), `resolved_row_key` (composite foreign key, set only when resolved), eligibility and reasons. Index `(snapshot_id, resolved_row_key, eligibility)`. |
| `source_reference_record` | `(snapshot_id, table_name, source_position)` | `record_json`: a verbatim untranslatable record (remedy, author, note, image). |
| `import_anomaly` | `(snapshot_id, seq)` | `type`, `row_keys_json`, `native_id`, `source_position`, `detail`. Never label text. |

Imports write in batches of at most 5,000 rows, each in its own transaction, under a `STAGING` snapshot, and publish with one final short transaction. A failed import deletes its staged rows; one killed mid-import is cleaned up by the next import that holds the workspace lock.

## M8 export

Write a versioned manifest, ordered UTF-8 JSONL and a separate SQLite localization table with equivalent records keyed by snapshot, row key and target language. Include native ID, path and source hashes, candidate provenance, quality flags and explicit missing or failure status. Check counts, key sets and logical field parity before atomic publication to new paths. Refuse aliases of input files. Mark partial exports explicitly. Exclude API credentials, raw provider payloads and private notes.
