package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.sqlite.SqliteWorkspaceStorage;
import com.github.denrzv.repertorytranslator.application.importing.Registration;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotStore;
import com.github.denrzv.repertorytranslator.application.importing.StagingWriter;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceLock;
import com.github.denrzv.repertorytranslator.domain.coverage.Scope;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.domain.source.RubricHierarchy;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;
import com.github.denrzv.repertorytranslator.domain.source.SuppliedLocalization;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStore;
import com.github.denrzv.repertorytranslator.application.memory.MemoryWriter;
import com.github.denrzv.repertorytranslator.application.memory.RevisionKind;
import com.github.denrzv.repertorytranslator.application.memory.StoredEvidence;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;

/**
 * Test-only process for the multi-process lock tests (design D10, D12). It takes the workspace lock, stages work
 * as an interrupted command would, creates a managed temporary file, prints {@code READY <temporary file name>}
 * and then waits until its standard input closes or it is killed, holding the lock throughout.
 *
 * <p>Arguments: the workspace, then optionally a mode. {@code snapshot} (the default) stages one snapshot with one
 * rubric row; {@code memory} stages a {@code BUILD} memory revision with one committed evidence batch;
 * {@code reassess <evidence id>} stages a {@code BUILD} revision holding only a new assessment of published
 * evidence under a test rule version.
 */
public final class WorkspaceLockHolder {

    public static final String DATASET = "held";
    public static final String MEMORY_DATASET = "held-memory";
    public static final String TEST_RULE = "test-rule-v2";

    private WorkspaceLockHolder() {
    }

    public static void main(String[] args) throws IOException {
        Path workspace = Path.of(args[0]);
        String mode = args.length > 1 ? args[1] : "snapshot";
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        SqliteWorkspaceStorage storage = new SqliteWorkspaceStorage(Clock.systemUTC());
        try (WorkspaceLock lock = new LocalWorkspaceGuard().lock(workspace)) {
            switch (mode) {
                case "snapshot" -> stageSnapshot(storage, workspace);
                case "memory" -> stageMemory(storage, workspace);
                case "reassess" -> stageAssessment(storage, workspace, args[2]);
                default -> throw new IllegalArgumentException("unknown mode " + mode);
            }
            Path temporary = lock.temporaryFiles().create();
            Files.writeString(temporary, "held");
            out.println("READY " + temporary.getFileName());
            System.in.transferTo(java.io.OutputStream.nullOutputStream());
        }
    }

    private static void stageSnapshot(SqliteWorkspaceStorage storage, Path workspace) {
        try (SnapshotStore store = storage.openForImport(workspace)) {
            String digest = "a".repeat(64);
            long id = store.createStaging(new SnapshotRef(new DatasetId(DATASET), "jsonl", 1, digest),
                    new SnapshotInfo.Input(digest, 1, "held.jsonl"),
                    new Registration(Registration.UNKNOWN, Registration.UNKNOWN, Rights.DEFAULT));
            StagingWriter writer = store.writer(id);
            writer.rubric(new SourceRubric(new RowKey("h1"), 1,
                    new RubricHierarchy(new NativeId(TypedValue.ofText("1")), null, TypedValue.NULL, null, null),
                    "Held", SuppliedLocalization.NONE, Scope.ALL, List.of()));
            writer.flush();
        }
    }

    private static void stageMemory(SqliteWorkspaceStorage storage, Path workspace) {
        try (MemoryStore store = storage.openForWrite(workspace)) {
            long revision = store.createStagingRevision(RevisionKind.BUILD);
            MemoryWriter writer = store.writer(revision);
            Evidence evidence = Evidence.supplied(new Evidence.Location(new DatasetId(MEMORY_DATASET),
                    MEMORY_DATASET + ":jsonl:1:" + "b".repeat(64), "h1", TypedValue.ofText("1"), "ALL"),
                    new Evidence.Content("en", "ru", PathKind.RESOLVED, "restless", List.of("Sleep", "night"),
                            "беспокойный"), null, Rights.DEFAULT);
            writer.evidence(evidence, evidence.keys(), null);
            writer.assessment(evidence.evidenceId(), new StoredEvidence.Assessment(EvidenceFlagger.VERSION, 0,
                    revision, Set.of()));
            writer.flush();
        }
    }

    private static void stageAssessment(SqliteWorkspaceStorage storage, Path workspace, String evidenceId) {
        try (MemoryStore store = storage.openForWrite(workspace)) {
            long revision = store.createStagingRevision(RevisionKind.BUILD);
            MemoryWriter writer = store.writer(revision);
            writer.assessment(evidenceId, new StoredEvidence.Assessment(TEST_RULE, 0, revision,
                    Set.of(EvidenceFlag.NO_CYRILLIC)));
            writer.flush();
        }
    }
}
