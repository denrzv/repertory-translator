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

## M8 export

Write a versioned manifest, ordered UTF-8 JSONL and a separate SQLite localization table with equivalent records keyed by snapshot, row key and target language. Include native ID, path and source hashes, candidate provenance, quality flags and explicit missing or failure status. Check counts, key sets and logical field parity before atomic publication to new paths. Refuse aliases of input files. Mark partial exports explicitly. Exclude API credentials, raw provider payloads and private notes.
