-- M3 translation planning (translation-planning, design D8). Applied scripts are never edited.
-- Plans are staged and published like snapshots and memory revisions. Published plans and their items are never
-- updated or deleted. Translation units and effective inputs are content-addressed and insert-if-absent; recovery
-- never deletes them. No source, memory or glossary table is changed.

CREATE TABLE translation_plan (
    plan_id INTEGER PRIMARY KEY AUTOINCREMENT,
    plan_digest TEXT NOT NULL UNIQUE CHECK (length(plan_digest) = 64),
    status TEXT NOT NULL CHECK (status IN ('STAGING', 'PUBLISHED')),
    snapshot_id INTEGER NOT NULL REFERENCES dataset_snapshot (snapshot_id),
    dataset_id TEXT NOT NULL,
    snapshot_ref TEXT NOT NULL,
    rights_external_processing TEXT NOT NULL CHECK (rights_external_processing IN ('PERMITTED', 'DENIED', 'UNKNOWN')),
    rights_cross_dataset_reuse TEXT NOT NULL CHECK (rights_cross_dataset_reuse IN ('PERMITTED', 'DENIED', 'UNKNOWN')),
    rights_redistribution TEXT NOT NULL CHECK (rights_redistribution IN ('PERMITTED', 'DENIED', 'UNKNOWN')),
    mode TEXT NOT NULL CHECK (mode IN ('FILL_MISSING', 'TRANSLATE_ALL')),
    memory_only INTEGER NOT NULL CHECK (memory_only IN (0, 1)),
    priority TEXT NOT NULL CHECK (priority IN ('PATH_COVERAGE', 'SOURCE')),
    rank_batch_size INTEGER NOT NULL CHECK (rank_batch_size BETWEEN 1 AND 10000),
    source_language TEXT NOT NULL,
    target_language TEXT NOT NULL,
    memory_revision INTEGER NOT NULL CHECK (memory_revision >= 0),
    glossary_version INTEGER NOT NULL CHECK (glossary_version >= 0),
    definition_json TEXT NOT NULL,
    profile_sha256 TEXT CHECK (profile_sha256 IS NULL OR length(profile_sha256) = 64),
    profile_json TEXT,
    report_format TEXT NOT NULL CHECK (report_format IN ('tp-report-v1')),
    report_json TEXT NOT NULL,
    item_count INTEGER NOT NULL CHECK (item_count >= 1),
    dispatchable INTEGER NOT NULL CHECK (dispatchable IN (0, 1)),
    dispatch_block_reason TEXT CHECK (dispatch_block_reason IS NULL
        OR dispatch_block_reason IN ('NO_PROVIDER_ITEMS', 'EXTERNAL_PROCESSING_NOT_PERMITTED')),
    created_at TEXT NOT NULL,
    CHECK ((profile_sha256 IS NULL) = (profile_json IS NULL)),
    CHECK ((dispatchable = 1) = (dispatch_block_reason IS NULL))
);

CREATE INDEX translation_plan_status ON translation_plan (status, plan_id);
CREATE INDEX translation_plan_languages ON translation_plan (source_language, target_language, status);

CREATE TABLE translation_unit (
    unit_id TEXT PRIMARY KEY NOT NULL CHECK (length(unit_id) = 64),
    source_language TEXT NOT NULL,
    target_language TEXT NOT NULL,
    strategy TEXT NOT NULL CHECK (strategy IN ('TREE_LABEL', 'FLAT_PATH')),
    source_text TEXT NOT NULL,
    context_json TEXT NOT NULL,
    source_code_points INTEGER NOT NULL CHECK (source_code_points >= 0),
    context_code_points INTEGER NOT NULL CHECK (context_code_points >= 0),
    CHECK (strategy = 'TREE_LABEL' OR context_json = '[]')
);

CREATE TABLE effective_input (
    effective_input_id TEXT PRIMARY KEY NOT NULL CHECK (length(effective_input_id) = 64),
    unit_id TEXT NOT NULL REFERENCES translation_unit (unit_id),
    glossary_json TEXT NOT NULL,
    hints_json TEXT NOT NULL,
    glossary_code_points INTEGER NOT NULL CHECK (glossary_code_points >= 0),
    hint_code_points INTEGER NOT NULL CHECK (hint_code_points >= 0)
);

CREATE TABLE plan_item (
    plan_id INTEGER NOT NULL REFERENCES translation_plan (plan_id),
    position INTEGER NOT NULL CHECK (position >= 1),
    snapshot_id INTEGER NOT NULL,
    row_key TEXT NOT NULL,
    unit_id TEXT NOT NULL REFERENCES translation_unit (unit_id),
    effective_input_id TEXT NOT NULL REFERENCES effective_input (effective_input_id),
    route TEXT NOT NULL CHECK (route IN ('MEMORY', 'PROVIDER', 'UNMATCHED')),
    label_state TEXT NOT NULL CHECK (label_state IN ('MISSING', 'SUPPLIED')),
    memory_decision TEXT NOT NULL CHECK (memory_decision IN ('REUSABLE', 'SUGGESTION', 'HINT', 'CONFLICT',
        'NO_MATCH', 'QUARANTINED')),
    memory_tier TEXT NOT NULL,
    memory_result_sha256 TEXT NOT NULL CHECK (length(memory_result_sha256) = 64),
    reuse_text TEXT,
    reuse_evidence_json TEXT,
    glossary_entries_json TEXT NOT NULL,
    hints_excluded INTEGER NOT NULL CHECK (hints_excluded >= 0),
    local_apply TEXT NOT NULL,
    remote_translation TEXT NOT NULL,
    remote_verification TEXT NOT NULL,
    context_hash TEXT NOT NULL CHECK (length(context_hash) = 64),
    round INTEGER NOT NULL CHECK (round >= 0),
    credit INTEGER NOT NULL CHECK (credit >= 0),
    item_json TEXT NOT NULL,
    PRIMARY KEY (plan_id, position),
    UNIQUE (plan_id, row_key),
    FOREIGN KEY (snapshot_id, row_key) REFERENCES source_rubric (snapshot_id, row_key),
    CHECK ((route = 'MEMORY') = (reuse_text IS NOT NULL AND reuse_evidence_json IS NOT NULL))
);

CREATE INDEX plan_item_effective_input ON plan_item (effective_input_id);
CREATE INDEX plan_item_unit ON plan_item (unit_id);
