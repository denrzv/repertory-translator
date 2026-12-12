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

/**
 * Test-only process for the multi-process lock tests (design D12). It takes the workspace lock, stages one snapshot
 * with one rubric row, creates a managed temporary file, prints {@code READY <temporary file name>} and then waits
 * until its standard input closes or it is killed, holding the lock throughout.
 */
public final class WorkspaceLockHolder {

    public static final String DATASET = "held";

    private WorkspaceLockHolder() {
    }

    public static void main(String[] args) throws IOException {
        Path workspace = Path.of(args[0]);
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        try (WorkspaceLock lock = new LocalWorkspaceGuard().lock(workspace);
                SnapshotStore store = new SqliteWorkspaceStorage(Clock.systemUTC()).openForImport(workspace)) {
            String digest = "a".repeat(64);
            long id = store.createStaging(new SnapshotRef(new DatasetId(DATASET), "jsonl", 1, digest),
                    new SnapshotInfo.Input(digest, 1, "held.jsonl"),
                    new Registration(Registration.UNKNOWN, Registration.UNKNOWN, Rights.DEFAULT));
            StagingWriter writer = store.writer(id);
            writer.rubric(new SourceRubric(new RowKey("h1"), 1,
                    new RubricHierarchy(new NativeId(TypedValue.ofText("1")), null, TypedValue.NULL, null, null),
                    "Held", SuppliedLocalization.NONE, Scope.ALL, List.of()));
            writer.flush();
            Path temporary = lock.temporaryFiles().create();
            Files.writeString(temporary, "held");
            out.println("READY " + temporary.getFileName());
            System.in.transferTo(java.io.OutputStream.nullOutputStream());
        }
    }
}
