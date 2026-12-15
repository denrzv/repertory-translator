package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.accounting.AccountingStorage;
import com.github.denrzv.repertorytranslator.application.coverage.SnapshotQueries;
import com.github.denrzv.repertorytranslator.application.coverage.SnapshotQueriesFactory;
import com.github.denrzv.repertorytranslator.application.execution.ExecutionStorage;
import com.github.denrzv.repertorytranslator.application.execution.RunQueries;
import com.github.denrzv.repertorytranslator.application.execution.RunQueryStorage;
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
        GlossaryStorage, PlanStorage, ProviderStorage, RunStorage, RunQueryStorage, AccountingStorage,
        ExecutionStorage {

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

    @Override
    public RunQueries openRunForRead(Path workspaceDirectory) {
        return new SqliteRunQueries(workspace.openForRead(workspaceDirectory));
    }

    /**
     * Runs one accounting transaction with {@code BEGIN IMMEDIATE}, so concurrent writers on separate connections
     * serialize rather than both reading then failing to upgrade their transaction. The ledger itself never
     * commits; this outer boundary does.
     */
    @Override
    public <T> T inTransaction(Path workspaceDirectory, AccountingStorage.Transaction<T> work) {
        java.sql.Connection connection = workspace.openForWrite(workspaceDirectory);
        try {
            return inTransaction(connection, work);
        } finally {
            SqliteWorkspace.closeQuietly(connection);
        }
    }

    /** Runs one accounting transaction on {@code connection} without closing it. */
    <T> T inTransaction(java.sql.Connection connection, AccountingStorage.Transaction<T> work) {
        try {
            execute(connection, "BEGIN IMMEDIATE");
            T result = work.run(new SqliteReservationLedger(connection, clock));
            execute(connection, "COMMIT");
            return result;
        } catch (java.sql.SQLException e) {
            rollbackQuietly(connection);
            throw new IllegalStateException("cannot run the accounting transaction", e);
        } catch (RuntimeException | Error e) {
            rollbackQuietly(connection);
            throw e;
        }
    }

    /**
     * Runs one execution transaction with {@code BEGIN IMMEDIATE}: the persistent ledger, run/attempt/work-item
     * writes and candidate/selection writes commit together or roll back together, strictly outside HTTP.
     */
    @Override
    public <T> T inExecutionTransaction(Path workspaceDirectory, ExecutionStorage.Transaction<T> work) {
        java.sql.Connection connection = workspace.openForWrite(workspaceDirectory);
        try {
            execute(connection, "BEGIN IMMEDIATE");
            T result = work.run(new SqliteExecutionTransaction(connection, clock));
            execute(connection, "COMMIT");
            return result;
        } catch (java.sql.SQLException e) {
            rollbackQuietly(connection);
            throw new IllegalStateException("cannot run the execution transaction", e);
        } catch (RuntimeException | Error e) {
            rollbackQuietly(connection);
            throw e;
        } finally {
            SqliteWorkspace.closeQuietly(connection);
        }
    }

    private static void execute(java.sql.Connection connection, String sql) throws java.sql.SQLException {
        try (java.sql.Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static void rollbackQuietly(java.sql.Connection connection) {
        try {
            execute(connection, "ROLLBACK");
        } catch (java.sql.SQLException ignored) {
            // The original failure is reported instead.
        }
    }
}
