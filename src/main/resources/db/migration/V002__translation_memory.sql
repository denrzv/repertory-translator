-- M2 translation memory and glossary (translation-memory, design D3). Applied scripts are never edited.
-- Evidence keeps its snapshot reference and rights as values: imported evidence may come from a snapshot that
-- is not in this workspace. Revision foreign keys are enforced. Rows are never updated, except a revision's
-- STAGING -> PUBLISHED transition.

CREATE TABLE memory_revision (
    revision_id INTEGER PRIMARY KEY AUTOINCREMENT,
    kind TEXT NOT NULL CHECK (kind IN ('BUILD', 'IMPORT', 'DECISION', 'POLICY')),
    status TEXT NOT NULL CHECK (status IN ('STAGING', 'PUBLISHED')),
    created_at TEXT NOT NULL,
    summary_json TEXT
);

CREATE TABLE memory_evidence (
    evidence_id TEXT PRIMARY KEY NOT NULL CHECK (length(evidence_id) = 64),
    revision_id INTEGER NOT NULL REFERENCES memory_revision (revision_id),
    origin TEXT NOT NULL CHECK (origin IN ('SUPPLIED_LABEL')),
    quality TEXT NOT NULL CHECK (quality IN ('IMPORTED_UNVERIFIED')),
    dataset_id TEXT NOT NULL,
    snapshot_ref TEXT NOT NULL,
    row_key TEXT NOT NULL,
    native_id NOT NULL,
    source_scope TEXT NOT NULL,
    source_language TEXT NOT NULL,
    target_language TEXT NOT NULL,
    path_kind TEXT NOT NULL CHECK (path_kind IN ('RESOLVED', 'UNRESOLVED', 'FLAT')),
    source_text TEXT NOT NULL,
    context_json TEXT NOT NULL,
    target_text TEXT NOT NULL,
    upstream_tag TEXT,
    reuse_scope TEXT NOT NULL CHECK (reuse_scope = 'ANY_DATASET' OR reuse_scope LIKE 'DATASET:%'),
    rights_external_processing TEXT NOT NULL CHECK (rights_external_processing IN ('PERMITTED', 'DENIED', 'UNKNOWN')),
    rights_cross_dataset_reuse TEXT NOT NULL CHECK (rights_cross_dataset_reuse IN ('PERMITTED', 'DENIED', 'UNKNOWN')),
    rights_redistribution TEXT NOT NULL CHECK (rights_redistribution IN ('PERMITTED', 'DENIED', 'UNKNOWN')),
    identity_version TEXT NOT NULL,
    bundle_sha256 TEXT CHECK (bundle_sha256 IS NULL OR length(bundle_sha256) = 64)
);

CREATE INDEX memory_evidence_revision ON memory_evidence (revision_id);
CREATE INDEX memory_evidence_dataset ON memory_evidence (dataset_id, snapshot_ref);

CREATE TABLE memory_evidence_assessment (
    evidence_id TEXT NOT NULL REFERENCES memory_evidence (evidence_id),
    evidence_rule TEXT NOT NULL,
    seq INTEGER NOT NULL CHECK (seq >= 1),
    revision_id INTEGER NOT NULL REFERENCES memory_revision (revision_id),
    auto_flags_json TEXT NOT NULL,
    PRIMARY KEY (evidence_id, evidence_rule),
    UNIQUE (evidence_id, seq)
);

CREATE INDEX memory_evidence_assessment_revision ON memory_evidence_assessment (revision_id);

CREATE TABLE memory_evidence_key (
    evidence_id TEXT NOT NULL REFERENCES memory_evidence (evidence_id),
    key_kind TEXT NOT NULL CHECK (key_kind IN ('EXACT_PATH', 'CHAPTER_PARENT', 'PARENT', 'TEXT')),
    key_hash TEXT NOT NULL CHECK (length(key_hash) = 64),
    PRIMARY KEY (evidence_id, key_kind)
);

-- Key hashes include their kind, so the hash alone identifies a key.
CREATE INDEX memory_evidence_key_lookup ON memory_evidence_key (key_hash);

CREATE TABLE memory_evidence_decision (
    evidence_id TEXT NOT NULL REFERENCES memory_evidence (evidence_id),
    seq INTEGER NOT NULL CHECK (seq >= 1),
    kind TEXT NOT NULL CHECK (kind IN ('REJECT', 'FLAG', 'CLEAR')),
    reason TEXT NOT NULL,
    decided_at TEXT NOT NULL,
    revision_id INTEGER NOT NULL REFERENCES memory_revision (revision_id),
    source TEXT NOT NULL CHECK (source IN ('LOCAL', 'BUNDLE')),
    PRIMARY KEY (evidence_id, seq)
);

CREATE INDEX memory_evidence_decision_revision ON memory_evidence_decision (revision_id);

CREATE TABLE memory_evidence_policy (
    dataset_id TEXT NOT NULL,
    policy_version INTEGER NOT NULL CHECK (policy_version >= 1),
    revision_id INTEGER NOT NULL REFERENCES memory_revision (revision_id),
    caps_json TEXT NOT NULL,
    reason TEXT NOT NULL,
    created_at TEXT NOT NULL,
    PRIMARY KEY (dataset_id, policy_version)
);

CREATE TABLE glossary_version (
    version INTEGER PRIMARY KEY CHECK (version >= 1),
    kind TEXT NOT NULL CHECK (kind IN ('APPROVE', 'RETIRE')),
    created_at TEXT NOT NULL
);

CREATE TABLE glossary_entry (
    entry_id TEXT PRIMARY KEY NOT NULL,
    source_language TEXT NOT NULL,
    target_language TEXT NOT NULL,
    source_term TEXT NOT NULL,
    source_term_key TEXT NOT NULL,
    target_term TEXT NOT NULL,
    dataset_id TEXT,
    chapter_context TEXT,
    chapter_context_key TEXT,
    note TEXT,
    approved_in_version INTEGER NOT NULL UNIQUE REFERENCES glossary_version (version),
    CHECK ((chapter_context IS NULL) = (chapter_context_key IS NULL))
);

CREATE INDEX glossary_entry_term ON glossary_entry (source_language, target_language, source_term_key);

CREATE TABLE glossary_retirement (
    entry_id TEXT PRIMARY KEY NOT NULL REFERENCES glossary_entry (entry_id),
    retired_in_version INTEGER NOT NULL UNIQUE REFERENCES glossary_version (version),
    reason TEXT NOT NULL
);
