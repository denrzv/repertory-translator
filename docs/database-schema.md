# Logical SQLite workspace

The following groups guide migrations at their owning milestones. Introduce only tables required by an approved change. Keep source files read-only, enable foreign keys on workspace connections and serialize short writes.

| Stage | Tables | Identity and invariants |
|---|---|---|
| M1 | dataset, dataset_snapshot, source_rubric, rubric_path | Unique source + digest + adapter version. Primary key (snapshot_id, row_key). Index native_id separately. Parent keys stay inside a snapshot. |
| M2 | memory_revision, memory_evidence, memory_evidence_assessment, memory_evidence_key, memory_evidence_decision, memory_evidence_invalidation, memory_evidence_policy, glossary_version, glossary_entry, glossary_retirement | See [M2 tables as delivered](#m2-tables-as-delivered). No materialized match table and no request cache. |
| M3 | translation_unit, translation_plan, plan_item | Bind ordered plan items to immutable input, context and policy hashes. |
| M4–5 | translation_candidate, active_translation | Immutable candidate revisions; append-only active selection history with one active candidate per source row and target language. No request cache. |
| M5 | translation_run, work_item, translation_attempt, usage_event, budget_reservation, budget_ledger_projection, accounting_event | Unique run/item and attempt sequence. Record unknown dispatch outcomes. Use exact scale-6 integer minor units and one currency per reservation. See [M5 tables as delivered](#m5-tables-as-delivered). |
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

## M2 tables as delivered

Migrations `V002__translation_memory.sql` and `V003__memory_invalidation.sql` add the following tables (see [translation-memory.md](translation-memory.md) for the rules). Nothing is updated in place except a revision's `STAGING` → `PUBLISHED` transition; evidence, assessments, decisions, invalidations, policy versions and glossary rows are append-only. Evidence has no foreign key to `dataset_snapshot`, because imported evidence may come from a snapshot that is not in the workspace; it keeps the snapshot reference and rights as values. Revision foreign keys are enforced. Status, upstream class and caps are computed at read time, never stored.

| Table | Key | Contents and invariants |
|---|---|---|
| `memory_revision` | `revision_id` (`AUTOINCREMENT`, never reused) | `kind` (`BUILD`, `IMPORT`, `DECISION`, `POLICY`), `status` (`STAGING`, `PUBLISHED`), `created_at`, `summary_json`. Reads see only published revisions at or before the revision read. |
| `memory_evidence` | `evidence_id` (`tm-evidence-id-v1`) | `revision_id`, `origin` (`SUPPLIED_LABEL`), `quality` (`IMPORTED_UNVERIFIED`), dataset, snapshot reference, row key, untyped `native_id`, source scope, language pair, path kind, verbatim source text, `context_json` (verbatim ancestor texts), verbatim target text, literal `upstream_tag`, `reuse_scope` (`ANY_DATASET` or `DATASET:<id>`), three rights columns, `identity_version`, `bundle_sha256` (local only, never exported). |
| `memory_evidence_assessment` | `(evidence_id, evidence_rule)` | Unique per-entry `seq` in append order, `revision_id`, `auto_flags_json` (sorted flag names). |
| `memory_evidence_key` | `(evidence_id, key_kind)` | `key_hash` (`tm-key-v1`, kind included); index on `key_hash`. |
| `memory_evidence_decision` | `(evidence_id, seq)` | `kind` (`REJECT`, `FLAG`, `CLEAR`), `reason`, `decided_at`, `revision_id`, `source` (`LOCAL`, `BUNDLE`). |
| `memory_evidence_invalidation` (V003) | `evidence_id` | `revision_id`, `snapshot_ref`, `reason` (`SOURCE_MISMATCH`, `RIGHTS_MISMATCH`, `ASSESSMENT_MISMATCH`). At most one per entry; appended when the entry disagrees with the local snapshot it names, by snapshot `import` or `memory build`. The entry is `INVALIDATED` from that revision on. |
| `memory_evidence_policy` | `(dataset_id, policy_version)` | `revision_id`, `caps_json` (all five upstream classes), `reason`, `created_at`. |
| `glossary_version` | `version` | `kind` (`APPROVE`, `RETIRE`), `created_at`. |
| `glossary_entry` | `entry_id` (`g<version>`) | Language pair, `source_term` and its case-folded key, `target_term`, optional `dataset_id` and `chapter_context` with its key, `note`, unique `approved_in_version`. |
| `glossary_retirement` | `entry_id` | Unique `retired_in_version`, `reason`. |

Builds and imports write in batches of at most 5,000 rows under a staging revision and publish in one short transaction. Every mutating command first deletes the rows of abandoned staging snapshots and staging revisions, checking the staging status in each deleting transaction.

## M3 tables as delivered

Migration `V004__translation_planning.sql` adds the following tables (see [translation-planning.md](translation-planning.md) for the rules). It adds tables only; source and memory tables are unchanged. A plan's rows are written once and never updated, except the plan's `STAGING` → `PUBLISHED` transition. Readers see `PUBLISHED` plans only.

| Table | Key | Contents and invariants |
|---|---|---|
| `translation_plan` | `plan_id` (`AUTOINCREMENT`, never reused) | Unique `plan_digest` (`tp-id-v1`); `status` (`STAGING`, `PUBLISHED`); `snapshot_id` (FK), `dataset_id`, `snapshot_ref`; the snapshot's three rights decisions as pinned; `mode` (`FILL_MISSING`, `TRANSLATE_ALL`); `memory_only`; `priority` (`PATH_COVERAGE`, `SOURCE`); `rank_batch_size` (1–10,000); language pair; pinned `memory_revision` and `glossary_version`; `definition_json` (the canonical definition); `profile_sha256` and `profile_json` (both null or both set); `report_format` (`tp-report-v1`); `report_json` (the stored report, never rewritten); `item_count` (at least 1); `dispatchable` and `dispatch_block_reason` (null exactly when dispatchable); `created_at`. |
| `translation_unit` | `unit_id` (`tu-id-v1`) | Language pair, `strategy` (`TREE_LABEL`, `FLAT_PATH`; flat units have no context), verbatim `source_text`, `context_json` (verbatim ancestor texts), code-point counts. Inserted if absent; never updated or deleted. |
| `effective_input` | `effective_input_id` (`tp-input-v1`) | `unit_id` (FK); `glossary_json` (the transmitted entries as a flat list of `entryId, sourceTerm, targetTerm` triples, by entry ID); `hints_json` (the transmitted hint texts, in order); code-point counts. Inserted if absent; never updated or deleted. |
| `plan_item` | `(plan_id, position)` | Unique `(plan_id, row_key)`; `(snapshot_id, row_key)` FK to `source_rubric`; `unit_id` and `effective_input_id` (FKs); `route` (`MEMORY`, `PROVIDER`, `UNMATCHED`); `label_state` (`MISSING`, `SUPPLIED`); `memory_decision`, `memory_tier`, `memory_result_sha256` (`tp-lookup-v1`); `reuse_text` and `reuse_evidence_json` (set exactly for `MEMORY`); `glossary_entries_json`; `hints_excluded`; `local_apply`, `remote_translation`, `remote_verification` (`tp-elig-v1` values); `context_hash` (`tp-ctx-v1`); `round`, `credit`; `item_json` (the per-item object exactly as `plan show --jsonl` prints it). |

Plan creation stages the plan row, writes items, units and effective inputs in batches of at most 5,000 in their own transactions, and publishes in one short transaction. Every mutating command first deletes the items of `STAGING` plans in batches and then the plan rows, checking the status in each deleting transaction. Units and effective inputs are content-addressed and never deleted: an orphan left by a killed creation is harmless and is reused by a later plan with the same value.

`report_json`, `item_count`, `local_apply` and `item_json` go beyond the minimal column list of the design: storing the rendered report and item objects is what makes `plan show` byte-identical to the preview under the same release, independently of later workspace changes.

## M5 tables as delivered

Migrations [`V005__execution.sql`](../src/main/resources/db/migration/V005__execution.sql) and [`V006__execution_indexes.sql`](../src/main/resources/db/migration/V006__execution_indexes.sql) add the execution and accounting tables plus two additive lookup indexes; rules are in [execution.md](execution.md). Source, memory, glossary and plan tables are unchanged.

- `translation_run`, `work_item`, `translation_attempt`: staged then published run with fixed plan-order work items and bound attempts; work-item identity is immutable, published items cannot be deleted, and retry/concurrency columns are inert.
- `translation_candidate`, `active_translation`: immutable candidates with basic provenance and append-only selection history; memory candidates have no fabricated external identifiers and selections never change supplied labels. No request cache exists.
- `usage_event`, `budget_reservation`, `budget_ledger_projection`, `accounting_event`: append-only usage and accounting events with a transactional four-balance projection in exact scale-6 minor units, one currency per reservation; triggers reject mutation of events and invalid bindings.
- `glossary_resolution` remains inert because M5 Lite disables external glossaries.

## M8 export

The minimal `run export` JSONL belongs to M5 Lite. M8, if needed, adds a versioned manifest, ordered UTF-8 JSONL and a separate SQLite localization table with equivalent records keyed by snapshot, row key and target language. Include native ID, path and source hashes, candidate provenance, quality flags and explicit missing or failure status. Check counts, key sets and logical field parity before atomic publication to new paths. Refuse aliases of input files. Mark partial exports explicitly. Exclude API credentials, raw provider payloads and private notes.
