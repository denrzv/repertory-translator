-- M1 source import (import-synthesis, design D5). Applied scripts are never edited.
-- Native ID columns have no declared type, so SQLite keeps each value's storage class (INTEGER or TEXT).

CREATE TABLE dataset (
    dataset_id TEXT PRIMARY KEY NOT NULL
);

CREATE TABLE dataset_snapshot (
    snapshot_id INTEGER PRIMARY KEY,
    snapshot_ref TEXT NOT NULL UNIQUE,
    dataset_id TEXT NOT NULL REFERENCES dataset (dataset_id),
    input_sha256 TEXT NOT NULL CHECK (length(input_sha256) = 64),
    input_size INTEGER NOT NULL CHECK (input_size >= 0),
    input_file_name TEXT NOT NULL,
    adapter_id TEXT NOT NULL,
    adapter_version INTEGER NOT NULL CHECK (adapter_version >= 1),
    structure_kind TEXT CHECK (structure_kind IN ('EXPLICIT_PARENT', 'FLAT_PATH')),
    source_language TEXT,
    schema_fingerprint TEXT,
    edition TEXT NOT NULL,
    license_evidence TEXT NOT NULL,
    rights_external_processing TEXT NOT NULL CHECK (rights_external_processing IN ('PERMITTED', 'DENIED', 'UNKNOWN')),
    rights_cross_dataset_reuse TEXT NOT NULL CHECK (rights_cross_dataset_reuse IN ('PERMITTED', 'DENIED', 'UNKNOWN')),
    rights_redistribution TEXT NOT NULL CHECK (rights_redistribution IN ('PERMITTED', 'DENIED', 'UNKNOWN')),
    status TEXT NOT NULL CHECK (status IN ('STAGING', 'PUBLISHED')),
    imported_at TEXT NOT NULL,
    rubric_count INTEGER,
    chapter_count INTEGER,
    remedy_link_count INTEGER,
    reference_count INTEGER,
    other_dataset_record_count INTEGER,
    quarantined_row_count INTEGER,
    quarantined_link_count INTEGER,
    content_digest TEXT,
    content_digest_version TEXT,
    UNIQUE (dataset_id, input_sha256, adapter_id, adapter_version),
    CHECK (status = 'STAGING' OR (structure_kind IS NOT NULL AND source_language IS NOT NULL
        AND schema_fingerprint IS NOT NULL AND content_digest IS NOT NULL AND content_digest_version IS NOT NULL
        AND rubric_count IS NOT NULL))
);

CREATE TABLE source_chapter (
    snapshot_id INTEGER NOT NULL REFERENCES dataset_snapshot (snapshot_id),
    source_position INTEGER NOT NULL,
    native_id NOT NULL,
    name TEXT,
    supplied_name_ru TEXT,
    scope TEXT NOT NULL,
    raw_json TEXT NOT NULL,
    PRIMARY KEY (snapshot_id, source_position)
);

CREATE TABLE source_rubric (
    snapshot_id INTEGER NOT NULL REFERENCES dataset_snapshot (snapshot_id),
    row_key TEXT NOT NULL,
    source_position INTEGER NOT NULL,
    native_id NOT NULL,
    parent_native_id,
    chapter_native_id,
    level INTEGER,
    ordinal INTEGER,
    source_text TEXT NOT NULL,
    supplied_ru TEXT,
    supplied_comment_ru TEXT,
    supplied_ru_source TEXT,
    scope TEXT NOT NULL,
    raw_json TEXT NOT NULL,
    PRIMARY KEY (snapshot_id, row_key),
    UNIQUE (snapshot_id, source_position)
);

CREATE INDEX source_rubric_native_id ON source_rubric (snapshot_id, native_id);

CREATE TABLE rubric_path (
    snapshot_id INTEGER NOT NULL,
    row_key TEXT NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('RESOLVED', 'UNRESOLVED', 'FLAT')),
    parent_row_key TEXT,
    depth INTEGER CHECK (depth IS NULL OR depth BETWEEN 0 AND 255),
    ancestors_json TEXT NOT NULL,
    path_digest TEXT,
    unresolved_reason TEXT,
    eligibility TEXT NOT NULL CHECK (eligibility IN ('ELIGIBLE', 'QUARANTINED')),
    quarantine_reasons_json TEXT NOT NULL,
    PRIMARY KEY (snapshot_id, row_key),
    FOREIGN KEY (snapshot_id, row_key) REFERENCES source_rubric (snapshot_id, row_key),
    FOREIGN KEY (snapshot_id, parent_row_key) REFERENCES source_rubric (snapshot_id, row_key),
    CHECK ((kind = 'RESOLVED') = (depth IS NOT NULL AND path_digest IS NOT NULL)),
    CHECK ((kind = 'UNRESOLVED') = (unresolved_reason IS NOT NULL))
);

CREATE INDEX rubric_path_parent ON rubric_path (snapshot_id, parent_row_key);

CREATE TABLE source_remedy_link (
    snapshot_id INTEGER NOT NULL REFERENCES dataset_snapshot (snapshot_id),
    source_position INTEGER NOT NULL,
    rubric_native_id NOT NULL,
    remedy_native_id,
    grade,
    author_code,
    flags,
    raw_json TEXT NOT NULL,
    resolved_row_key TEXT,
    resolution TEXT NOT NULL CHECK (resolution IN ('RESOLVED', 'AMBIGUOUS', 'MISSING')),
    eligibility TEXT NOT NULL CHECK (eligibility IN ('ELIGIBLE', 'QUARANTINED')),
    quarantine_reasons_json TEXT NOT NULL,
    PRIMARY KEY (snapshot_id, source_position),
    FOREIGN KEY (snapshot_id, resolved_row_key) REFERENCES source_rubric (snapshot_id, row_key),
    CHECK ((resolution = 'RESOLVED') = (resolved_row_key IS NOT NULL))
);

CREATE INDEX source_remedy_link_rubric ON source_remedy_link (snapshot_id, resolved_row_key, eligibility);

CREATE TABLE source_reference_record (
    snapshot_id INTEGER NOT NULL REFERENCES dataset_snapshot (snapshot_id),
    table_name TEXT NOT NULL,
    source_position INTEGER NOT NULL,
    record_json TEXT NOT NULL,
    PRIMARY KEY (snapshot_id, table_name, source_position)
);

CREATE TABLE import_anomaly (
    snapshot_id INTEGER NOT NULL REFERENCES dataset_snapshot (snapshot_id),
    seq INTEGER NOT NULL,
    type TEXT NOT NULL,
    row_keys_json TEXT NOT NULL,
    native_id,
    source_position INTEGER NOT NULL,
    detail TEXT NOT NULL,
    PRIMARY KEY (snapshot_id, seq)
);
