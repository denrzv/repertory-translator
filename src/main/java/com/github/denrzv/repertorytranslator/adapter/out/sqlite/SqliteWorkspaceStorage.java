package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.coverage.SnapshotQueries;
import com.github.denrzv.repertorytranslator.application.coverage.SnapshotQueriesFactory;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotStore;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotStoreFactory;
import java.nio.file.Path;
import java.time.Clock;

/** Opens SQLite workspace stores for imports and read-only queries for coverage. */
public final class SqliteWorkspaceStorage implements SnapshotStoreFactory, SnapshotQueriesFactory {

    private final SqliteWorkspace workspace;
    private final Clock clock;

    public SqliteWorkspaceStorage(Clock clock) {
        this.workspace = new SqliteWorkspace(clock);
        this.clock = clock;
    }

    @Override
    public SnapshotStore openForImport(Path workspaceDirectory) {
        return new SqliteSnapshotStore(workspace.openForWrite(workspaceDirectory), clock);
    }

    @Override
    public SnapshotQueries openForRead(Path workspaceDirectory) {
        return new SqliteSnapshotQueries(workspace.openForRead(workspaceDirectory));
    }
}
