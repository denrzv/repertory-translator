-- Invalidations of stored evidence that disagrees with the local snapshot it names (translation-memory, design
-- D12). Applied scripts are never edited. A row is appended, never updated: at most one per evidence entry, owned
-- by the memory revision that records it, so reads at earlier revisions are unaffected.

CREATE TABLE memory_evidence_invalidation (
    evidence_id TEXT PRIMARY KEY NOT NULL REFERENCES memory_evidence (evidence_id),
    revision_id INTEGER NOT NULL REFERENCES memory_revision (revision_id),
    snapshot_ref TEXT NOT NULL,
    reason TEXT NOT NULL CHECK (reason IN ('SOURCE_MISMATCH', 'RIGHTS_MISMATCH', 'ASSESSMENT_MISMATCH'))
);

CREATE INDEX memory_evidence_invalidation_revision ON memory_evidence_invalidation (revision_id);
