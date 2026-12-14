package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.coverage.SnapshotQueries;
import com.github.denrzv.repertorytranslator.application.coverage.SnapshotQueriesFactory;
import com.github.denrzv.repertorytranslator.application.execution.RunRepository;
import com.github.denrzv.repertorytranslator.application.execution.RunStorage;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotStore;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryQueries;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryStorage;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryStore;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotStoreFactory;
import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStorage;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStore;
import com.github.denrzv.repertorytranslator.application.planning.PlanQueries;
import com.github.denrzv.repertorytranslator.application.planning.PlanStorage;
import com.github.denrzv.repertorytranslator.application.planning.PlanStore;
import com.github.denrzv.repertorytranslator.application.provider.ProviderQueries;
import com.github.denrzv.repertorytranslator.application.provider.ProviderStorage;
import java.nio.file.Path;
import java.time.Clock;

/** Opens SQLite workspace stores for imports and memory writes, and read-only queries for reports. */
public final class SqliteWorkspaceStorage implements SnapshotStoreFactory, SnapshotQueriesFactory, MemoryStorage,
        GlossaryStorage, PlanStorage, ProviderStorage, RunStorage {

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

    @Override
    public MemoryStore openForWrite(Path workspaceDirectory) {
        return new SqliteMemoryStore(workspace.openForWrite(workspaceDirectory), clock);
    }

    @Override
    public MemoryQueries openForMemoryRead(Path workspaceDirectory) {
        return new SqliteMemoryQueries(workspace.openForRead(workspaceDirectory));
    }

    @Override
    public GlossaryStore openGlossaryForWrite(Path workspaceDirectory) {
        return new SqliteGlossaryStore(workspace.openForWrite(workspaceDirectory), clock);
    }

    @Override
    public GlossaryQueries openGlossaryForRead(Path workspaceDirectory) {
        return new SqliteGlossaryStore(workspace.openForRead(workspaceDirectory));
    }

    @Override
    public PlanStore openPlanForWrite(Path workspaceDirectory) {
        return new SqlitePlanStore(workspace.openForWrite(workspaceDirectory), clock);
    }

    @Override
    public PlanQueries openPlanForRead(Path workspaceDirectory) {
        return new SqlitePlanQueries(workspace.openForRead(workspaceDirectory));
    }

    @Override
    public ProviderQueries openProviderForRead(Path workspaceDirectory) {
        return new SqliteProviderQueries(workspace.openForRead(workspaceDirectory));
    }

    @Override
    public RunRepository openRunForWrite(Path workspaceDirectory) {
        return new SqliteRunStore(workspace.openForWrite(workspaceDirectory), clock);
    }
}
