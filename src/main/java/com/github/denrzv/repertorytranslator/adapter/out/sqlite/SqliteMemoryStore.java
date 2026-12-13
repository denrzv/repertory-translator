package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.memory.MemoryStore;
import com.github.denrzv.repertorytranslator.application.memory.MemoryWriter;
import com.github.denrzv.repertorytranslator.application.memory.RevisionKind;
import com.github.denrzv.repertorytranslator.application.memory.SourceRow;
import com.github.denrzv.repertorytranslator.application.memory.StoredEvidence;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.EvidencePolicy;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * The memory store on the locked writing connection (design D3, D10). Builds and imports stage rows under a
 * {@code STAGING} revision and publish it in one short transaction; decisions and policies append a published
 * revision and their row in one transaction. No row is ever updated except a revision's publication.
 */
final class SqliteMemoryStore extends SqliteMemoryQueries implements MemoryStore {

    private static final String PUBLISHED = "PUBLISHED";
    private static final int IN_CHUNK = 500;

    private final Clock clock;
    private final List<SqliteMemoryWriter> writers = new ArrayList<>();
    private final SqliteSnapshotStore snapshots;

    SqliteMemoryStore(Connection connection, Clock clock) {
        super(connection);
        this.clock = clock;
        this.snapshots = new SqliteSnapshotStore(connection, clock);
    }

    @Override
    public int recoverAbandonedWork() {
        return snapshots.removeAbandonedStaging();
    }

    @Override
    public long createStagingRevision(RevisionKind kind) {
        return write("cannot create a memory revision", () -> insertRevision(kind, "STAGING", null));
    }

    @Override
    public MemoryWriter writer(long revision) {
        SqliteMemoryWriter writer = new SqliteMemoryWriter(connection, revision);
        writers.add(writer);
        return writer;
    }

    @Override
    public void publish(long revision, Map<String, Long> summary) {
        write("cannot publish the memory revision", () -> {
            try (PreparedStatement s = connection.prepareStatement("UPDATE memory_revision SET status = 'PUBLISHED',"
                    + " summary_json = ? WHERE revision_id = ? AND status = 'STAGING'")) {
                s.setString(1, JsonCodec.counts(summary));
                s.setLong(2, revision);
                if (s.executeUpdate() != 1) {
                    throw new IllegalStateException("revision " + revision + " is not a staging revision");
                }
            }
            return null;
        });
    }

    @Override
    public void discard(long revision) {
        rollbackQuietly();
        write("cannot remove a staging memory revision",
                () -> SqliteRecovery.removeStagingRevision(connection, revision));
    }

    @Override
    public Set<String> existingIds(Collection<String> evidenceIds) {
        return read(() -> {
            Set<String> found = new HashSet<>();
            List<String> ids = List.copyOf(evidenceIds);
            for (int i = 0; i < ids.size(); i += IN_CHUNK) {
                List<String> chunk = ids.subList(i, Math.min(ids.size(), i + IN_CHUNK));
                try (PreparedStatement s = connection.prepareStatement("SELECT e.evidence_id FROM memory_evidence e"
                        + " JOIN memory_revision rv ON rv.revision_id = e.revision_id AND rv.status = 'PUBLISHED'"
                        + " WHERE e.evidence_id IN (" + placeholders(chunk.size()) + ")")) {
                    bindAll(s, 1, chunk);
                    try (ResultSet r = s.executeQuery()) {
                        while (r.next()) {
                            found.add(r.getString(1));
                        }
                    }
                }
            }
            return found;
        });
    }

    @Override
    public List<StoredEvidence> evidenceByIds(Collection<String> evidenceIds, long revision) {
        return read(() -> load(List.copyOf(new TreeSet<>(evidenceIds)), revision));
    }

    @Override
    public void forEachEvidenceOfSnapshot(SnapshotRef ref, long revision, Consumer<StoredEvidence> consumer) {
        String after = "";
        while (true) {
            String from = after;
            List<StoredEvidence> page = read(() -> {
                List<String> ids = new ArrayList<>();
                try (PreparedStatement s = connection.prepareStatement("SELECT e.evidence_id FROM memory_evidence e"
                        + PUBLISHED_AT.formatted("e") + " WHERE e.dataset_id = ? AND e.snapshot_ref = ?"
                        + " AND e.evidence_id > ? ORDER BY e.evidence_id LIMIT " + IN_CHUNK)) {
                    s.setLong(1, revision);
                    s.setString(2, ref.dataset().value());
                    s.setString(3, ref.toString());
                    s.setString(4, from);
                    try (ResultSet r = s.executeQuery()) {
                        while (r.next()) {
                            ids.add(r.getString(1));
                        }
                    }
                }
                return load(ids, revision);
            });
            if (page.isEmpty()) {
                return;
            }
            page.forEach(consumer);
            after = page.getLast().id();
        }
    }

    @Override
    public void forEachStagingSourceRow(long snapshotId, Consumer<SourceRow> consumer) {
        forEachSourceRowOf(snapshotId, consumer);
    }

    @Override
    public Map<String, StoredEvidence.Assessment> assessments(Collection<String> evidenceIds, String rule) {
        return read(() -> {
            Map<String, StoredEvidence.Assessment> found = new HashMap<>();
            List<String> ids = List.copyOf(evidenceIds);
            for (int i = 0; i < ids.size(); i += IN_CHUNK) {
                List<String> chunk = ids.subList(i, Math.min(ids.size(), i + IN_CHUNK));
                try (PreparedStatement s = connection.prepareStatement("SELECT a.evidence_id, a.evidence_rule,"
                        + " a.seq, a.revision_id, a.auto_flags_json FROM memory_evidence_assessment a"
                        + " JOIN memory_revision rv ON rv.revision_id = a.revision_id AND rv.status = 'PUBLISHED'"
                        + " WHERE a.evidence_rule = ? AND a.evidence_id IN (" + placeholders(chunk.size()) + ")")) {
                    s.setString(1, rule);
                    bindAll(s, 2, chunk);
                    try (ResultSet r = s.executeQuery()) {
                        while (r.next()) {
                            found.put(r.getString(1), assessment(r));
                        }
                    }
                }
            }
            return found;
        });
    }

    @Override
    public long appendDecision(String evidenceId, DecisionKind kind, String reason) {
        return write("cannot record the decision", () -> {
            long revision = insertRevision(RevisionKind.DECISION, PUBLISHED, Map.of("decisions", 1L));
            try (PreparedStatement s = connection.prepareStatement("INSERT INTO memory_evidence_decision"
                    + " (evidence_id, seq, kind, reason, decided_at, revision_id, source)"
                    + " SELECT ?1, COALESCE(MAX(seq), 0) + 1, ?2, ?3, ?4, ?5, 'LOCAL'"
                    + " FROM memory_evidence_decision WHERE evidence_id = ?1")) {
                s.setString(1, evidenceId);
                s.setString(2, kind.name());
                s.setString(3, reason);
                s.setString(4, clock.instant().toString());
                s.setLong(5, revision);
                s.executeUpdate();
            }
            return revision;
        });
    }

    @Override
    public long appendPolicy(DatasetId dataset, EvidencePolicy policy, String reason) {
        return write("cannot record the evidence policy", () -> {
            long revision = insertRevision(RevisionKind.POLICY, PUBLISHED, Map.of("policies", 1L));
            try (PreparedStatement s = connection.prepareStatement("INSERT INTO memory_evidence_policy (dataset_id,"
                    + " policy_version, revision_id, caps_json, reason, created_at)"
                    + " SELECT ?1, COALESCE(MAX(policy_version), 0) + 1, ?2, ?3, ?4, ?5"
                    + " FROM memory_evidence_policy WHERE dataset_id = ?1")) {
                s.setString(1, dataset.value());
                s.setLong(2, revision);
                s.setString(3, caps(policy));
                s.setString(4, reason);
                s.setString(5, clock.instant().toString());
                s.executeUpdate();
            }
            return revision;
        });
    }

    @Override
    public void close() {
        writers.forEach(SqliteMemoryWriter::close);
        rollbackQuietly();
        super.close();
    }

    private long insertRevision(RevisionKind kind, String status, Map<String, Long> summary) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement("INSERT INTO memory_revision (kind, status,"
                + " created_at, summary_json) VALUES (?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            s.setString(1, kind.name());
            s.setString(2, status);
            s.setString(3, clock.instant().toString());
            s.setString(4, summary == null ? null : JsonCodec.counts(summary));
            s.executeUpdate();
            try (ResultSet keys = s.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("no revision ID was generated");
                }
                return keys.getLong(1);
            }
        }
    }

    /** Runs a write step in one transaction and commits it. */
    private <T> T write(String failure, Read<T> step) {
        try {
            T result = step.run();
            connection.commit();
            return result;
        } catch (SQLException e) {
            rollbackQuietly();
            throw new IllegalStateException(failure, e);
        } catch (RuntimeException e) {
            rollbackQuietly();
            throw e;
        }
    }
}
