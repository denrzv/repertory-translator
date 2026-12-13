package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.application.memory.PolicyVersion;
import com.github.denrzv.repertorytranslator.application.memory.Revision;
import com.github.denrzv.repertorytranslator.application.memory.RevisionKind;
import com.github.denrzv.repertorytranslator.application.memory.SourceRow;
import com.github.denrzv.repertorytranslator.application.memory.StoredEvidence;
import com.github.denrzv.repertorytranslator.domain.memory.ContextKeys;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidencePolicy;
import com.github.denrzv.repertorytranslator.domain.memory.InvalidationReason;
import com.github.denrzv.repertorytranslator.domain.memory.KeyKind;
import com.github.denrzv.repertorytranslator.domain.memory.Origin;
import com.github.denrzv.repertorytranslator.domain.memory.PolicyCap;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseScope;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.graph.Eligibility;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Revision-bounded memory reads (design D5) on either a read-only connection or the locked writing connection.
 * Every query joins the owning revision and requires it to be {@code PUBLISHED} and at or before R. On a
 * connection without auto-commit each method ends its read transaction, so no transaction stays open between
 * calls.
 */
class SqliteMemoryQueries implements MemoryQueries {

    static final String PUBLISHED_AT = " JOIN memory_revision rv ON rv.revision_id = %s.revision_id"
            + " AND rv.status = 'PUBLISHED' AND rv.revision_id <= ?";
    private static final String EVIDENCE_COLUMNS = "e.evidence_id, e.revision_id, e.origin, e.dataset_id,"
            + " e.snapshot_ref, e.row_key, e.native_id, e.source_scope, e.source_language, e.target_language,"
            + " e.path_kind, e.source_text, e.context_json, e.target_text, e.upstream_tag, e.reuse_scope,"
            + " e.rights_external_processing, e.rights_cross_dataset_reuse, e.rights_redistribution";
    private static final String EVIDENCE = "SELECT " + EVIDENCE_COLUMNS + " FROM memory_evidence e"
            + PUBLISHED_AT.formatted("e");
    private static final String SOURCE_ROWS_SELECT = "SELECT r.row_key, r.native_id, r.scope, p.kind,"
            + " p.ancestors_json, p.eligibility, r.source_text, r.supplied_ru, r.supplied_ru_source, r.source_position,"
            + " p.quarantine_reasons_json"
            + " FROM source_rubric r JOIN rubric_path p ON p.snapshot_id = r.snapshot_id AND p.row_key = r.row_key"
            + " WHERE r.snapshot_id = ?";
    private static final String SOURCE_ROWS_ORDER = " ORDER BY r.source_position LIMIT " + 5_000;
    /** The first page has no lower bound: source positions are source rowids and may be any 64-bit value. */
    private static final String SOURCE_ROWS_FIRST = SOURCE_ROWS_SELECT + SOURCE_ROWS_ORDER;
    private static final String SOURCE_ROWS_AFTER = SOURCE_ROWS_SELECT + " AND r.source_position > ?"
            + SOURCE_ROWS_ORDER;
    private static final int IN_CHUNK = 500;
    private static final int PAGE = 1_000;
    private static final String CANNOT_READ = "cannot read translation memory";

    final Connection connection;
    /** While true, reads do not end their transaction, so a sequence of reads sees one state. */
    private boolean holding;

    SqliteMemoryQueries(Connection connection) {
        this.connection = connection;
    }

    @Override
    public long latestPublishedRevision() {
        return read(() -> {
            try (PreparedStatement s = connection.prepareStatement(
                    "SELECT COALESCE(MAX(revision_id), 0) FROM memory_revision WHERE status = 'PUBLISHED'");
                    ResultSet r = s.executeQuery()) {
                return r.next() ? r.getLong(1) : 0L;
            }
        });
    }

    @Override
    public Optional<Revision> revision(long id) {
        return read(() -> {
            try (PreparedStatement s = connection.prepareStatement(
                    "SELECT kind, status, created_at FROM memory_revision WHERE revision_id = ?")) {
                s.setLong(1, id);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? Optional.of(new Revision(id, RevisionKind.valueOf(r.getString(1)),
                            "PUBLISHED".equals(r.getString(2)), r.getString(3))) : Optional.<Revision>empty();
                }
            }
        });
    }

    @Override
    public List<StoredEvidence> evidenceByKeys(Collection<String> keyHashes, long revision) {
        return read(() -> {
            Set<String> ids = new LinkedHashSet<>();
            List<String> hashes = List.copyOf(new LinkedHashSet<>(keyHashes));
            for (int i = 0; i < hashes.size(); i += IN_CHUNK) {
                List<String> chunk = hashes.subList(i, Math.min(hashes.size(), i + IN_CHUNK));
                String sql = "SELECT DISTINCT k.evidence_id FROM memory_evidence_key k"
                        + " JOIN memory_evidence e ON e.evidence_id = k.evidence_id" + PUBLISHED_AT.formatted("e")
                        + " WHERE k.key_hash IN (" + placeholders(chunk.size()) + ")";
                try (PreparedStatement s = connection.prepareStatement(sql)) {
                    s.setLong(1, revision);
                    bindAll(s, 2, chunk);
                    try (ResultSet r = s.executeQuery()) {
                        while (r.next()) {
                            ids.add(r.getString(1));
                        }
                    }
                }
            }
            return load(new ArrayList<>(new java.util.TreeSet<>(ids)), revision);
        });
    }

    @Override
    public Optional<StoredEvidence> evidence(String evidenceId, long revision) {
        return read(() -> load(List.of(evidenceId), revision).stream().findFirst());
    }

    @Override
    public void forEachEvidence(long revision, Consumer<StoredEvidence> consumer) {
        String after = "";
        while (true) {
            String from = after;
            List<StoredEvidence> page = read(() -> {
                List<String> ids = new ArrayList<>();
                try (PreparedStatement s = connection.prepareStatement("SELECT e.evidence_id FROM memory_evidence e"
                        + PUBLISHED_AT.formatted("e") + " WHERE e.evidence_id > ? ORDER BY e.evidence_id LIMIT "
                        + PAGE)) {
                    s.setLong(1, revision);
                    s.setString(2, from);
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
    public List<PolicyVersion> policies(long revision) {
        return read(() -> {
            List<PolicyVersion> versions = new ArrayList<>();
            try (PreparedStatement s = connection.prepareStatement("SELECT p.dataset_id, p.policy_version,"
                    + " p.revision_id, p.caps_json, p.reason, p.created_at FROM memory_evidence_policy p"
                    + PUBLISHED_AT.formatted("p") + " ORDER BY p.dataset_id, p.policy_version")) {
                s.setLong(1, revision);
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) {
                        versions.add(new PolicyVersion(new DatasetId(r.getString(1)), r.getInt(2), r.getLong(3),
                                parseCaps(r.getString(4)), r.getString(5), r.getString(6)));
                    }
                }
            }
            return versions;
        });
    }

    @Override
    public List<SnapshotInfo> publishedSnapshots(DatasetId dataset) {
        return read(() -> SnapshotRows.byDataset(connection, dataset.value()).stream()
                .map(SnapshotRows.Row::info).toList());
    }

    @Override
    public List<SnapshotInfo> allPublishedSnapshots() {
        return read(() -> SnapshotRows.all(connection).stream().map(SnapshotRows.Row::info).toList());
    }

    @Override
    public Optional<SnapshotInfo> publishedSnapshot(SnapshotRef ref) {
        return read(() -> SnapshotRows.byRef(connection, ref).map(SnapshotRows.Row::info));
    }

    @Override
    public void forEachSourceRow(SnapshotRef ref, Consumer<SourceRow> consumer) {
        long snapshotId = read(() -> SnapshotRows.byRef(connection, ref)
                .orElseThrow(() -> new IllegalStateException("snapshot " + ref + " is not published")).snapshotId());
        forEachSourceRowOf(snapshotId, consumer);
    }

    /**
     * Streams the rows of a snapshot by internal ID, published or staging, in source order: an unbounded first
     * page, then keyset pages after the last position read.
     */
    void forEachSourceRowOf(long snapshotId, Consumer<SourceRow> consumer) {
        Map<String, String> texts = read(() -> {
            Map<String, String> loaded = new HashMap<>();
            try (PreparedStatement s = connection.prepareStatement(
                    "SELECT row_key, source_text FROM source_rubric WHERE snapshot_id = ?")) {
                s.setLong(1, snapshotId);
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) {
                        loaded.put(r.getString(1), r.getString(2));
                    }
                }
            }
            return loaded;
        });
        Long after = null;
        while (true) {
            Long from = after;
            List<PositionedRow> page = read(() -> {
                List<PositionedRow> rows = new ArrayList<>();
                try (PreparedStatement s = connection.prepareStatement(
                        from == null ? SOURCE_ROWS_FIRST : SOURCE_ROWS_AFTER)) {
                    s.setLong(1, snapshotId);
                    if (from != null) {
                        s.setLong(2, from);
                    }
                    try (ResultSet r = s.executeQuery()) {
                        while (r.next()) {
                            rows.add(new PositionedRow(r.getLong(10), sourceRow(r, texts)));
                        }
                    }
                }
                return rows;
            });
            if (page.isEmpty()) {
                return;
            }
            page.forEach(p -> consumer.accept(p.row()));
            after = page.getLast().position();
        }
    }

    /** A source row with its source position, for paging. */
    private record PositionedRow(long position, SourceRow row) {
    }

    @Override
    public void close() {
        SqliteWorkspace.closeQuietly(connection);
    }

    private static SourceRow sourceRow(ResultSet r, Map<String, String> texts) throws SQLException {
        PathKind kind = PathKind.valueOf(r.getString(4));
        List<String> ancestors = kind == PathKind.RESOLVED
                ? JsonCodec.parseStrings(r.getString(5)).stream().map(texts::get).toList()
                : List.of();
        List<String> reasons = Eligibility.valueOf(r.getString(6)) == Eligibility.QUARANTINED
                ? JsonCodec.parseStrings(r.getString(11)) : List.of();
        return new SourceRow(r.getString(1), Values.read(r, 2), r.getString(3), kind, ancestors, reasons,
                r.getString(7), r.getString(8), r.getString(9));
    }

    /** Loads evidence with its keys, assessments and decisions at R, in the order of {@code ids}. */
    List<StoredEvidence> load(List<String> ids, long revision) throws SQLException {
        List<StoredEvidence> loaded = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i += IN_CHUNK) {
            loaded.addAll(loadChunk(ids.subList(i, Math.min(ids.size(), i + IN_CHUNK)), revision));
        }
        return loaded;
    }

    private List<StoredEvidence> loadChunk(List<String> ids, long revision) throws SQLException {
        String in = " IN (" + placeholders(ids.size()) + ")";
        Map<String, Evidence> evidence = new TreeMap<>();
        Map<String, Long> revisions = new HashMap<>();
        try (PreparedStatement s = connection.prepareStatement(EVIDENCE + " WHERE e.evidence_id" + in)) {
            s.setLong(1, revision);
            bindAll(s, 2, ids);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    evidence.put(r.getString(1), evidence(r));
                    revisions.put(r.getString(1), r.getLong(2));
                }
            }
        }
        if (evidence.isEmpty()) {
            return List.of();
        }
        Map<String, Map<KeyKind, String>> keys = keys(in, ids);
        Map<String, List<StoredEvidence.Assessment>> assessments = assessments(in, ids, revision);
        Map<String, List<StoredEvidence.Decision>> decisions = decisions(in, ids, revision);
        Map<String, StoredEvidence.Invalidation> invalidations = invalidations(in, ids, revision);
        List<StoredEvidence> result = new ArrayList<>(evidence.size());
        for (String id : ids) {
            Evidence e = evidence.get(id);
            if (e != null) {
                result.add(new StoredEvidence(e, revisions.get(id), new ContextKeys(keys.getOrDefault(id, Map.of())),
                        assessments.getOrDefault(id, List.of()), decisions.getOrDefault(id, List.of()),
                        invalidations.get(id)));
            }
        }
        return result;
    }

    private Map<String, StoredEvidence.Invalidation> invalidations(String in, List<String> ids, long revision)
            throws SQLException {
        Map<String, StoredEvidence.Invalidation> invalidations = new HashMap<>();
        try (PreparedStatement s = connection.prepareStatement("SELECT i.evidence_id, i.revision_id, i.snapshot_ref,"
                + " i.reason FROM memory_evidence_invalidation i" + PUBLISHED_AT.formatted("i")
                + " WHERE i.evidence_id" + in)) {
            s.setLong(1, revision);
            bindAll(s, 2, ids);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    invalidations.put(r.getString(1), new StoredEvidence.Invalidation(r.getLong(2), r.getString(3),
                            InvalidationReason.valueOf(r.getString(4))));
                }
            }
        }
        return invalidations;
    }

    private Map<String, Map<KeyKind, String>> keys(String in, List<String> ids) throws SQLException {
        Map<String, Map<KeyKind, String>> keys = new HashMap<>();
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT evidence_id, key_kind, key_hash FROM memory_evidence_key WHERE evidence_id" + in)) {
            bindAll(s, 1, ids);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    keys.computeIfAbsent(r.getString(1), k -> new EnumMap<>(KeyKind.class))
                            .put(KeyKind.valueOf(r.getString(2)), r.getString(3));
                }
            }
        }
        return keys;
    }

    private Map<String, List<StoredEvidence.Assessment>> assessments(String in, List<String> ids, long revision)
            throws SQLException {
        Map<String, List<StoredEvidence.Assessment>> assessments = new HashMap<>();
        try (PreparedStatement s = connection.prepareStatement("SELECT a.evidence_id, a.evidence_rule, a.seq,"
                + " a.revision_id, a.auto_flags_json FROM memory_evidence_assessment a" + PUBLISHED_AT.formatted("a")
                + " WHERE a.evidence_id" + in + " ORDER BY a.evidence_id, a.seq")) {
            s.setLong(1, revision);
            bindAll(s, 2, ids);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    assessments.computeIfAbsent(r.getString(1), k -> new ArrayList<>()).add(assessment(r));
                }
            }
        }
        return assessments;
    }

    private Map<String, List<StoredEvidence.Decision>> decisions(String in, List<String> ids, long revision)
            throws SQLException {
        Map<String, List<StoredEvidence.Decision>> decisions = new HashMap<>();
        try (PreparedStatement s = connection.prepareStatement("SELECT d.evidence_id, d.seq, d.kind, d.reason,"
                + " d.decided_at, d.revision_id, d.source FROM memory_evidence_decision d"
                + PUBLISHED_AT.formatted("d") + " WHERE d.evidence_id" + in + " ORDER BY d.evidence_id, d.seq")) {
            s.setLong(1, revision);
            bindAll(s, 2, ids);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    decisions.computeIfAbsent(r.getString(1), k -> new ArrayList<>())
                            .add(new StoredEvidence.Decision(r.getInt(2), DecisionKind.valueOf(r.getString(3)),
                                    r.getString(4), r.getString(5), r.getLong(6), r.getString(7)));
                }
            }
        }
        return decisions;
    }

    /** Reads an assessment from columns 2 to 5: rule, seq, revision and flags. */
    static StoredEvidence.Assessment assessment(ResultSet r) throws SQLException {
        Set<EvidenceFlag> flags = EnumSet.noneOf(EvidenceFlag.class);
        JsonCodec.parseStrings(r.getString(5)).forEach(f -> flags.add(EvidenceFlag.valueOf(f)));
        return new StoredEvidence.Assessment(r.getString(2), r.getInt(3), r.getLong(4), flags);
    }

    private static Evidence evidence(ResultSet r) throws SQLException {
        Evidence.Location location = new Evidence.Location(new DatasetId(r.getString(4)), r.getString(5),
                r.getString(6), Values.read(r, 7), r.getString(8));
        Evidence.Content content = new Evidence.Content(r.getString(9), r.getString(10),
                PathKind.valueOf(r.getString(11)), r.getString(12), JsonCodec.parseStrings(r.getString(13)),
                r.getString(14));
        Rights rights = new Rights(RightsDecision.valueOf(r.getString(17)), RightsDecision.valueOf(r.getString(18)),
                RightsDecision.valueOf(r.getString(19)));
        return new Evidence(r.getString(1), Origin.valueOf(r.getString(3)), location, content, r.getString(15),
                ReuseScope.parse(r.getString(16)), rights);
    }

    static EvidencePolicy parseCaps(String json) {
        Map<UpstreamClass, PolicyCap> caps = new EnumMap<>(UpstreamClass.class);
        JsonCodec.parseStringMap(json).forEach((k, v) -> caps.put(UpstreamClass.valueOf(k), PolicyCap.valueOf(v)));
        return new EvidencePolicy(caps);
    }

    static String caps(EvidencePolicy policy) {
        Map<String, String> caps = new java.util.LinkedHashMap<>();
        policy.caps().forEach((k, v) -> caps.put(k.name(), v.name()));
        return JsonCodec.stringMap(caps);
    }

    static String placeholders(int count) {
        return String.join(", ", java.util.Collections.nCopies(count, "?"));
    }

    static void bindAll(PreparedStatement statement, int first, List<String> values) throws SQLException {
        for (int i = 0; i < values.size(); i++) {
            statement.setString(first + i, values.get(i));
        }
    }

    /** A read step that may throw {@link SQLException}. */
    @FunctionalInterface
    interface Read<T> {
        T run() throws SQLException;
    }

    /** Runs a read and ends its transaction on a connection without auto-commit. */
    <T> T read(Read<T> step) {
        try {
            T result = step.run();
            endRead();
            return result;
        } catch (SQLException e) {
            rollbackQuietly();
            throw new IllegalStateException(CANNOT_READ, e);
        }
    }

    private void endRead() throws SQLException {
        if (!holding && !connection.getAutoCommit()) {
            connection.commit();
        }
    }

    /** Runs {@code reads} in one read transaction and ends it afterwards. */
    <T> T consistently(java.util.function.Supplier<T> reads) {
        if (holding) {
            return reads.get();
        }
        try {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            holding = true;
            try {
                T result = reads.get();
                connection.commit();
                return result;
            } catch (RuntimeException e) {
                rollbackQuietly();
                throw e;
            } finally {
                holding = false;
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(CANNOT_READ, e);
        }
    }

    void rollbackQuietly() {
        try {
            if (!connection.getAutoCommit()) {
                connection.rollback();
            }
        } catch (SQLException ignored) {
            // The original failure is reported instead.
        }
    }
}
