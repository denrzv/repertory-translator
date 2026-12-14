package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStore;
import com.github.denrzv.repertorytranslator.application.memory.MemoryWriter;
import com.github.denrzv.repertorytranslator.application.memory.RevisionKind;
import com.github.denrzv.repertorytranslator.application.memory.StoredEvidence;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidencePolicy;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceStatus;
import com.github.denrzv.repertorytranslator.domain.memory.InvalidationReason;
import com.github.denrzv.repertorytranslator.domain.memory.PolicyCap;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteMemoryStoreTest {

    private static final String RULE = "tm-evidence-v1";
    private static final DatasetId DEMO = new DatasetId("demo");
    private static final String REF = "demo:jsonl:1:" + "0".repeat(64);
    private static final List<String> MEMORY_TABLES = List.of("memory_revision", "memory_evidence",
            "memory_evidence_assessment", "memory_evidence_key", "memory_evidence_decision", "memory_evidence_policy");
    private static final String INVALIDATION_COUNT = "SELECT count(*) FROM memory_evidence_invalidation";
    private static final List<String> SOURCE_TABLES = List.of("dataset", "dataset_snapshot", "source_chapter",
            "source_rubric", "rubric_path", "source_remedy_link", "source_reference_record", "import_anomaly");

    @TempDir
    Path workspace;

    private final SqliteWorkspaceStorage storage = new SqliteWorkspaceStorage(SqliteWorkspaceTest.CLOCK);

    @Test
    void v002AppliesToAnM1WorkspaceWithoutChangingSnapshots() throws SQLException {
        TestImports.importFile("jsonl", "demo", Path.of("src/test/resources/fixtures/jsonl/tree.jsonl"), workspace);
        downgradeToM1();
        List<String> before = dump(SOURCE_TABLES);
        assertThatThrownBy(() -> storage.openForMemoryRead(workspace)).isInstanceOf(WorkspaceRejected.class)
                .hasMessageContaining("needs migration 2").hasMessageContaining("memory build");

        storage.openForWrite(workspace).close();

        assertThat(dump(SOURCE_TABLES)).isEqualTo(before);
        assertThat(TestImports.rows(workspace, "PRAGMA foreign_key_check")).isEmpty();
        assertThat(TestImports.rows(workspace, "SELECT version FROM schema_migration")).containsExactly("1", "2",
                "3", "4", "5", "6");
    }

    @Test
    void v003AppliesToAnM2WorkspaceWithoutChangingMemory() throws SQLException {
        TestMemory.importMemoryFixture("mem-a", workspace);
        TestMemory.build("mem-a", workspace);
        try (Connection connection = DriverManager.getConnection(
                SqliteWorkspace.uri(workspace.resolve(SqliteWorkspace.DATABASE), "mode=rw"));
                Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE memory_evidence_invalidation");
            statement.execute("DELETE FROM schema_migration WHERE version = 3");
        }
        List<String> before = dump(MEMORY_TABLES);

        storage.openForWrite(workspace).close();

        assertThat(dump(MEMORY_TABLES)).isEqualTo(before);
        assertThat(TestImports.rows(workspace, "SELECT count(*) FROM memory_evidence_invalidation"))
                .containsExactly("0");
        assertThat(TestImports.rows(workspace, "SELECT version FROM schema_migration")).containsExactly("1", "2",
                "3", "4", "5", "6");
    }

    @Test
    void largeStagedBuildCommitsBatchesAndIsInvisibleUntilPublished() throws SQLException {
        long revision;
        try (MemoryStore store = storage.openForWrite(workspace)) {
            revision = store.createStagingRevision(RevisionKind.BUILD);
            MemoryWriter writer = store.writer(revision);
            for (int i = 0; i < MemoryWriter.BATCH_SIZE + 1; i++) {
                stage(writer, evidence("r" + i, "сон " + i));
            }
            assertThat(count("memory_evidence")).as("a batch was committed before publish").isPositive();
            try (MemoryQueries reader = storage.openForMemoryRead(workspace)) {
                assertThat(reader.latestPublishedRevision()).isZero();
                assertThat(reader.evidence(evidence("r0", "сон 0").evidenceId(), revision)).isEmpty();
            }
            writer.flush();
            store.publish(revision, Map.of("added", (long) MemoryWriter.BATCH_SIZE + 1));
        }
        try (MemoryQueries reader = storage.openForMemoryRead(workspace)) {
            assertThat(reader.latestPublishedRevision()).isEqualTo(revision);
            StoredEvidence stored = reader.evidence(evidence("r0", "сон 0").evidenceId(), revision).orElseThrow();
            assertThat(stored.evidence()).isEqualTo(evidence("r0", "сон 0"));
            assertThat(stored.keys()).isEqualTo(stored.evidence().keys());
            assertThat(stored.assessments()).singleElement().extracting(StoredEvidence.Assessment::rule)
                    .isEqualTo(RULE);
        }
    }

    @Test
    void readsAtARevisionIgnoreLaterDecisionsAndStagingRows() throws SQLException {
        Evidence e = evidence("r1", "сон");
        long built = publishBuild(e);
        try (MemoryStore store = storage.openForWrite(workspace)) {
            long rejected = store.appendDecision(e.evidenceId(), DecisionKind.REJECT, "wrong polarity");
            long staging = store.createStagingRevision(RevisionKind.BUILD);
            store.writer(staging).decision(e.evidenceId(), new StoredEvidence.Decision(0, DecisionKind.CLEAR, "x",
                    "2026-12-12T10:00:00Z", staging, "LOCAL"));
            store.writer(staging).flush();

            assertThat(store.evidence(e.evidenceId(), built).orElseThrow().status()).isEqualTo(EvidenceStatus.ACTIVE);
            assertThat(store.evidence(e.evidenceId(), rejected).orElseThrow().status())
                    .isEqualTo(EvidenceStatus.REJECTED);
            assertThat(store.evidence(e.evidenceId(), staging).orElseThrow().decisions())
                    .as("staging rows are never read").hasSize(1);
            assertThat(store.latestPublishedRevision()).isEqualTo(rejected);
        }
    }

    @Test
    void revisionIdsAreNeverReusedAndKindsIncludePolicy() throws SQLException {
        try (MemoryStore store = storage.openForWrite(workspace)) {
            long discarded = store.createStagingRevision(RevisionKind.BUILD);
            store.discard(discarded);
            long policy = store.appendPolicy(DEMO, EvidencePolicy.DEFAULT.with(Map.of(UpstreamClass.MISSING,
                    PolicyCap.NONE)), "trusted fixture");
            assertThat(policy).isGreaterThan(discarded);
            assertThat(store.revision(discarded)).isEmpty();
            assertThat(store.revision(policy).orElseThrow().kind()).isEqualTo(RevisionKind.POLICY);
            assertThat(store.policies(policy)).singleElement().satisfies(v -> {
                assertThat(v.version()).isEqualTo(1);
                assertThat(v.policy().cap(UpstreamClass.MISSING)).isEqualTo(PolicyCap.NONE);
            });
            assertThat(store.policies(discarded)).isEmpty();
        }
    }

    @Test
    void appendOnlyWritesLeaveEarlierRowsByteIdentical() throws SQLException {
        Evidence e = evidence("r1", "сон");
        publishBuild(e);
        List<String> before = dump(MEMORY_TABLES);
        try (MemoryStore store = storage.openForWrite(workspace)) {
            store.appendDecision(e.evidenceId(), DecisionKind.FLAG, "check");
            store.appendPolicy(DEMO, EvidencePolicy.DEFAULT, "default");
        }
        assertThat(dump(MEMORY_TABLES)).containsAll(before);
    }

    @Test
    void recoveryRemovesOnlyRowsOfStagingRevisions() throws SQLException {
        Evidence e = evidence("r1", "сон");
        publishBuild(e);
        try (MemoryStore store = storage.openForWrite(workspace)) {
            store.appendDecision(e.evidenceId(), DecisionKind.REJECT, "wrong polarity");
        }
        List<String> published = dump(MEMORY_TABLES);
        try (MemoryStore store = storage.openForWrite(workspace)) {
            long staging = store.createStagingRevision(RevisionKind.BUILD);
            MemoryWriter writer = store.writer(staging);
            writer.assessment(e.evidenceId(), new StoredEvidence.Assessment("test-rule-v2", 0, staging,
                    EnumSet.of(EvidenceFlag.NO_CYRILLIC)));
            writer.decision(e.evidenceId(), new StoredEvidence.Decision(0, DecisionKind.CLEAR, "staged",
                    "2026-12-12T10:00:00Z", staging, "LOCAL"));
            writer.invalidation(e.evidenceId(), e.location().snapshotRef(), InvalidationReason.RIGHTS_MISMATCH);
            stage(writer, evidence("r2", "ночь"));
            writer.flush();
        }
        assertThat(dump(MEMORY_TABLES)).isNotEqualTo(published);
        assertThat(TestImports.rows(workspace, INVALIDATION_COUNT)).containsExactly("1");

        try (MemoryStore store = storage.openForWrite(workspace)) {
            store.recoverAbandonedWork();
        }

        List<String> recovered = dump(MEMORY_TABLES);
        assertThat(recovered).isEqualTo(published);
        assertThat(TestImports.rows(workspace, INVALIDATION_COUNT)).as("the staged invalidation is removed")
                .containsExactly("0");
        try (MemoryQueries reader = storage.openForMemoryRead(workspace)) {
            assertThat(reader.evidence(e.evidenceId(), reader.latestPublishedRevision()).orElseThrow().status())
                    .isEqualTo(EvidenceStatus.REJECTED);
        }
    }

    private long publishBuild(Evidence... entries) {
        try (MemoryStore store = storage.openForWrite(workspace)) {
            long revision = store.createStagingRevision(RevisionKind.BUILD);
            MemoryWriter writer = store.writer(revision);
            for (Evidence e : entries) {
                stage(writer, e);
            }
            writer.flush();
            store.publish(revision, Map.of("added", (long) entries.length));
            return revision;
        }
    }

    private static void stage(MemoryWriter writer, Evidence e) {
        writer.evidence(e, e.keys(), null);
        writer.assessment(e.evidenceId(), new StoredEvidence.Assessment(RULE, 0, 0, Set.of()));
    }

    static Evidence evidence(String rowKey, String target) {
        return Evidence.supplied(new Evidence.Location(DEMO, REF, rowKey, TypedValue.ofText(rowKey), "ALL"),
                new Evidence.Content("en", "ru", PathKind.RESOLVED, "Sleep " + rowKey, List.of("Head"), target),
                "7.0 path", Rights.DEFAULT);
    }

    private long count(String table) throws SQLException {
        return Long.parseLong(TestImports.rows(workspace, "SELECT count(*) FROM " + table).getFirst());
    }

    /** Every row of the given tables as text, in rowid order. */
    private List<String> dump(List<String> tables) throws SQLException {
        List<String> rows = new ArrayList<>();
        for (String table : tables) {
            TestImports.rows(workspace, "SELECT * FROM " + table + " ORDER BY rowid")
                    .forEach(row -> rows.add(table + "|" + row));
        }
        return rows;
    }

    /** Removes the V002 schema and its history row, leaving an M1 workspace. */
    private void downgradeToM1() throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                SqliteWorkspace.uri(workspace.resolve(SqliteWorkspace.DATABASE), "mode=rw"));
                Statement statement = connection.createStatement()) {
            for (String table : List.of("usage_event", "accounting_event", "active_translation",
                    "translation_candidate", "translation_attempt", "work_item", "translation_run",
                    "budget_ledger_projection", "budget_reservation", "glossary_resolution",
                    "plan_item", "effective_input", "translation_unit", "translation_plan",
                    "memory_evidence_invalidation", "glossary_retirement", "glossary_entry",
                    "glossary_version",
                    "memory_evidence_policy", "memory_evidence_decision", "memory_evidence_key",
                    "memory_evidence_assessment", "memory_evidence", "memory_revision")) {
                statement.execute("DROP TABLE " + table);
            }
            statement.execute("DELETE FROM schema_migration WHERE version >= 2");
            statement.execute("VACUUM");
        }
    }
}
