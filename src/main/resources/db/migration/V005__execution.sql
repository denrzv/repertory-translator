-- M5 resumable execution and budget accounting (execute-translation-runs, design D11). Applied scripts are never edited.
-- Runs are staged and published like plans. Recovery deletes only STAGING run rows and their work items. Candidates,
-- attempts, usage events, accounting events, selections and resolution rows are append-only. Monetary columns store
-- scale-6 integer minor units (never floating point); balances are a projection of accounting_event. No source,
-- memory, glossary or plan table is changed.

CREATE TABLE translation_run (
    run_id INTEGER PRIMARY KEY AUTOINCREMENT,
    plan_id INTEGER NOT NULL REFERENCES translation_plan (plan_id),
    plan_digest TEXT NOT NULL CHECK (length(plan_digest) = 64),
    provider TEXT NOT NULL CHECK (provider IN ('mock', 'deepl', 'openai')),
    settings_json TEXT NOT NULL,
    settings_fingerprint TEXT NOT NULL CHECK (length(settings_fingerprint) = 64),
    contract_version TEXT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('STAGING', 'PUBLISHED')),
    state TEXT NOT NULL CHECK (state IN ('ACTIVE', 'COMPLETED', 'UNRESOLVED')),
    concurrency INTEGER NOT NULL CHECK (concurrency BETWEEN 1 AND 16),
    max_attempts INTEGER NOT NULL CHECK (max_attempts BETWEEN 1 AND 10),
    retry_policy_identity TEXT NOT NULL,
    memory_revision INTEGER NOT NULL CHECK (memory_revision >= 0),
    glossary_version INTEGER NOT NULL CHECK (glossary_version >= 0),
    profile_digest TEXT CHECK (profile_digest IS NULL OR length(profile_digest) = 64),
    context_json TEXT NOT NULL,
    context_digest TEXT NOT NULL CHECK (length(context_digest) = 64),
    created_at TEXT NOT NULL
);

CREATE INDEX translation_run_status ON translation_run (status, run_id);

CREATE TABLE work_item (
    run_id INTEGER NOT NULL REFERENCES translation_run (run_id),
    position INTEGER NOT NULL CHECK (position >= 1),
    kind TEXT NOT NULL CHECK (kind IN ('DISPATCH', 'APPLY', 'BLOCKED', 'OVERSIZED', 'UNMATCHED')),
    target_id TEXT NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('PENDING', 'IN_FLIGHT', 'RETRY_WAIT', 'SUCCEEDED', 'FAILED',
        'UNRESOLVED', 'STALE')),
    terminal_reason TEXT,
    PRIMARY KEY (run_id, position)
);

CREATE TRIGGER work_item_insert_staging_only BEFORE INSERT ON work_item WHEN (SELECT status FROM translation_run WHERE run_id = NEW.run_id) <> 'STAGING' BEGIN SELECT RAISE(ABORT, 'work items may only be added to a staging run'); END;
CREATE TRIGGER work_item_delete_staging_only BEFORE DELETE ON work_item WHEN (SELECT status FROM translation_run WHERE run_id = OLD.run_id) <> 'STAGING' BEGIN SELECT RAISE(ABORT, 'work items of a published run are immutable'); END;
CREATE TRIGGER work_item_identity_immutable BEFORE UPDATE OF run_id, position, kind, target_id ON work_item WHEN (SELECT status FROM translation_run WHERE run_id = OLD.run_id) <> 'STAGING' OR (SELECT status FROM translation_run WHERE run_id = NEW.run_id) <> 'STAGING' BEGIN SELECT RAISE(ABORT, 'work item identity is immutable after publication'); END;

CREATE TABLE translation_attempt (
    run_id INTEGER NOT NULL,
    position INTEGER NOT NULL,
    sequence INTEGER NOT NULL CHECK (sequence >= 1),
    state TEXT NOT NULL CHECK (state IN ('IN_FLIGHT', 'SUCCEEDED', 'FAILED', 'RETRYABLE', 'UNRESOLVED')),
    operation TEXT NOT NULL CHECK (operation IN ('TRANSLATE', 'GLOSSARY_LOOKUP', 'GLOSSARY_ENTRIES',
        'GLOSSARY_CREATE')),
    request_id TEXT NOT NULL,
    contract_version TEXT NOT NULL,
    settings_fingerprint TEXT NOT NULL CHECK (length(settings_fingerprint) = 64),
    payload_digest TEXT NOT NULL CHECK (length(payload_digest) = 64),
    reservation_id TEXT,
    reserved_amount_minor INTEGER,
    failure_kind TEXT CHECK (failure_kind IS NULL OR failure_kind IN ('NOT_SENT', 'REJECTED', 'RATE_LIMITED',
        'QUOTA_EXHAUSTED', 'INVALID_OUTPUT', 'AMBIGUOUS')),
    reason TEXT,
    billing_certainty TEXT NOT NULL CHECK (billing_certainty IN ('NOT_TRANSMITTED', 'USAGE_REPORTED', 'UNKNOWN')),
    retry_count INTEGER NOT NULL CHECK (retry_count >= 0),
    next_retry_time TEXT,
    provider_request_id TEXT,
    trace_id TEXT,
    PRIMARY KEY (run_id, position, sequence),
    UNIQUE (run_id, position, sequence, operation),
    FOREIGN KEY (run_id, position) REFERENCES work_item (run_id, position)
);

CREATE TABLE translation_candidate (
    candidate_id INTEGER PRIMARY KEY AUTOINCREMENT,
    plan_id INTEGER NOT NULL REFERENCES translation_plan (plan_id),
    plan_digest TEXT NOT NULL CHECK (length(plan_digest) = 64),
    run_id INTEGER NOT NULL REFERENCES translation_run (run_id),
    position INTEGER NOT NULL,
    origin TEXT NOT NULL CHECK (origin IN ('MEMORY', 'MOCK', 'PROVIDER')),
    attempt_sequence INTEGER,
    operation TEXT CHECK (operation IS NULL OR operation IN ('TRANSLATE', 'GLOSSARY_LOOKUP',
        'GLOSSARY_ENTRIES', 'GLOSSARY_CREATE')),
    request_id TEXT,
    provider TEXT CHECK (provider IS NULL OR provider IN ('mock', 'deepl', 'openai')),
    contract_version TEXT,
    settings_fingerprint TEXT CHECK (settings_fingerprint IS NULL OR length(settings_fingerprint) = 64),
    model_type TEXT,
    effective_input_id TEXT NOT NULL CHECK (length(effective_input_id) = 64),
    unit_id TEXT NOT NULL CHECK (length(unit_id) = 64),
    snapshot_id INTEGER NOT NULL,
    row_key TEXT NOT NULL,
    target_text TEXT NOT NULL,
    quality TEXT NOT NULL CHECK (quality IN ('MACHINE_TRANSLATED', 'IMPORTED_UNVERIFIED', 'FAILED')),
    evidence_json TEXT NOT NULL,
    created_at TEXT NOT NULL,
    FOREIGN KEY (snapshot_id, row_key) REFERENCES source_rubric (snapshot_id, row_key),
    FOREIGN KEY (unit_id) REFERENCES translation_unit (unit_id),
    FOREIGN KEY (effective_input_id) REFERENCES effective_input (effective_input_id),
    FOREIGN KEY (run_id, position, attempt_sequence, operation) REFERENCES translation_attempt
        (run_id, position, sequence, operation),
    CHECK ((origin = 'MEMORY') = (provider IS NULL)),
    CHECK ((origin = 'MEMORY') = (request_id IS NULL)),
    CHECK ((origin = 'MEMORY') = (attempt_sequence IS NULL)),
    CHECK ((origin = 'MEMORY') = (operation IS NULL)),
    CHECK ((origin = 'MEMORY') = (model_type IS NULL)),
    CHECK ((origin = 'MEMORY') = (contract_version IS NULL)),
    CHECK ((origin = 'MEMORY') = (settings_fingerprint IS NULL)),
    CHECK (origin <> 'MOCK' OR provider = 'mock'),
    CHECK (origin <> 'PROVIDER' OR provider IN ('deepl', 'openai')),
    CHECK (origin <> 'MEMORY' OR quality = 'IMPORTED_UNVERIFIED'),
    CHECK (origin = 'MEMORY' OR quality <> 'IMPORTED_UNVERIFIED'),
    CHECK (origin <> 'MEMORY' OR evidence_json <> '[]')
);

CREATE INDEX translation_candidate_run ON translation_candidate (run_id, position);

CREATE TABLE active_translation (
    snapshot_id INTEGER NOT NULL,
    row_key TEXT NOT NULL,
    target_language TEXT NOT NULL,
    sequence INTEGER NOT NULL CHECK (sequence >= 1),
    candidate_id INTEGER REFERENCES translation_candidate (candidate_id),
    run_id INTEGER NOT NULL REFERENCES translation_run (run_id),
    selected_at TEXT NOT NULL,
    PRIMARY KEY (snapshot_id, row_key, target_language, sequence),
    FOREIGN KEY (snapshot_id, row_key) REFERENCES source_rubric (snapshot_id, row_key)
);

CREATE TABLE usage_event (
    run_id INTEGER NOT NULL REFERENCES translation_run (run_id),
    sequence INTEGER NOT NULL CHECK (sequence >= 1),
    request_id TEXT NOT NULL,
    position INTEGER NOT NULL CHECK (position >= 1),
    attempt_sequence INTEGER NOT NULL CHECK (attempt_sequence >= 1),
    operation TEXT NOT NULL CHECK (operation IN ('TRANSLATE', 'GLOSSARY_LOOKUP', 'GLOSSARY_ENTRIES',
        'GLOSSARY_CREATE')),
    provider TEXT NOT NULL CHECK (provider IN ('mock', 'deepl', 'openai')),
    contract_version TEXT NOT NULL,
    settings_fingerprint TEXT NOT NULL CHECK (length(settings_fingerprint) = 64),
    reserved_amount_minor INTEGER NOT NULL,
    currency TEXT NOT NULL,
    reported_usage TEXT NOT NULL,
    billing_certainty TEXT NOT NULL CHECK (billing_certainty IN ('NOT_TRANSMITTED', 'USAGE_REPORTED', 'UNKNOWN')),
    failure_kind TEXT CHECK (failure_kind IS NULL OR failure_kind IN ('NOT_SENT', 'REJECTED', 'RATE_LIMITED',
        'QUOTA_EXHAUSTED', 'INVALID_OUTPUT', 'AMBIGUOUS')),
    provider_request_id TEXT,
    trace_id TEXT,
    recorded_at TEXT NOT NULL,
    PRIMARY KEY (run_id, sequence),
    UNIQUE (run_id, position, attempt_sequence, operation),
    FOREIGN KEY (run_id, position, attempt_sequence, operation) REFERENCES translation_attempt
        (run_id, position, sequence, operation)
);

CREATE TRIGGER usage_event_no_update BEFORE UPDATE ON usage_event BEGIN SELECT RAISE(ABORT, 'usage events are append-only'); END;
CREATE TRIGGER usage_event_no_delete BEFORE DELETE ON usage_event BEGIN SELECT RAISE(ABORT, 'usage events are append-only'); END;

CREATE TABLE budget_reservation (
    reservation_id TEXT PRIMARY KEY NOT NULL,
    plan_id INTEGER NOT NULL REFERENCES translation_plan (plan_id),
    plan_digest TEXT NOT NULL CHECK (length(plan_digest) = 64),
    provider TEXT NOT NULL CHECK (provider IN ('mock', 'deepl', 'openai')),
    operation TEXT NOT NULL CHECK (operation IN ('TRANSLATE', 'GLOSSARY_LOOKUP', 'GLOSSARY_ENTRIES',
        'GLOSSARY_CREATE')),
    currency TEXT NOT NULL,
    budget_minor INTEGER NOT NULL CHECK (budget_minor >= 0),
    created_at TEXT NOT NULL
);

-- Transactional projection of the immutable accounting_event ledger. Events remain the source of truth; the
-- projection is updated in the same caller-owned transaction as each append and can be replayed or audited from
-- the events at a recovery boundary.
CREATE TABLE budget_ledger_projection (
    reservation_id TEXT PRIMARY KEY NOT NULL REFERENCES budget_reservation (reservation_id),
    outstanding_minor INTEGER NOT NULL CHECK (outstanding_minor >= 0),
    settled_minor INTEGER NOT NULL CHECK (settled_minor >= 0),
    unresolved_minor INTEGER NOT NULL CHECK (unresolved_minor >= 0),
    last_sequence INTEGER NOT NULL CHECK (last_sequence >= 0)
);

CREATE TABLE accounting_event (
    reservation_id TEXT NOT NULL REFERENCES budget_reservation (reservation_id),
    sequence INTEGER NOT NULL CHECK (sequence >= 1),
    kind TEXT NOT NULL CHECK (kind IN ('RESERVE', 'RELEASE', 'SETTLE', 'HOLD', 'RESOLVE')),
    amount_minor INTEGER NOT NULL CHECK (amount_minor >= 0),
    currency TEXT NOT NULL,
    attempt_run_id INTEGER NOT NULL,
    attempt_position INTEGER NOT NULL,
    attempt_sequence INTEGER NOT NULL,
    attempt_operation TEXT NOT NULL CHECK (attempt_operation IN ('TRANSLATE', 'GLOSSARY_LOOKUP',
        'GLOSSARY_ENTRIES', 'GLOSSARY_CREATE')),
    reason TEXT,
    recorded_at TEXT NOT NULL,
    PRIMARY KEY (reservation_id, sequence),
    FOREIGN KEY (attempt_run_id, attempt_position, attempt_sequence, attempt_operation) REFERENCES
        translation_attempt (run_id, position, sequence, operation)
);

CREATE UNIQUE INDEX accounting_event_once_per_attempt_kind ON accounting_event (attempt_run_id, attempt_position, attempt_sequence, attempt_operation, kind);
CREATE TRIGGER accounting_event_no_update BEFORE UPDATE ON accounting_event BEGIN SELECT RAISE(ABORT, 'accounting events are append-only'); END;
CREATE TRIGGER accounting_event_no_delete BEFORE DELETE ON accounting_event BEGIN SELECT RAISE(ABORT, 'accounting events are append-only'); END;
CREATE TRIGGER accounting_event_currency BEFORE INSERT ON accounting_event WHEN NEW.currency <> (SELECT currency FROM budget_reservation WHERE reservation_id = NEW.reservation_id) BEGIN SELECT RAISE(ABORT, 'accounting event currency must match its reservation'); END;
CREATE TRIGGER accounting_event_attempt_binding BEFORE INSERT ON accounting_event WHEN EXISTS (SELECT 1 FROM translation_attempt WHERE run_id = NEW.attempt_run_id AND position = NEW.attempt_position AND sequence = NEW.attempt_sequence AND operation = NEW.attempt_operation AND reservation_id IS NOT NEW.reservation_id) BEGIN SELECT RAISE(ABORT, 'accounting event attempt is not bound to the reservation'); END;

CREATE TABLE glossary_resolution (
    content_digest TEXT PRIMARY KEY NOT NULL CHECK (length(content_digest) = 64),
    claimed INTEGER NOT NULL CHECK (claimed IN (0, 1)),
    glossary_id TEXT,
    verified_at TEXT,
    attempt_ref TEXT
);
