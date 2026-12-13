package com.github.denrzv.repertorytranslator.application;

import com.github.denrzv.repertorytranslator.application.importing.WorkspaceGuard;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceLock;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * The shared lifecycle of every mutating command (design D10): check paths, acquire the workspace lock, open
 * (creating only where allowed) and migrate the workspace, recover abandoned work, then run the command body.
 * Nothing is written before the lock is held. Recovery removes only staging snapshots, staging memory revisions
 * and managed temporary files; published work is never touched, so a failure after a body's publishing
 * transaction leaves it intact.
 */
public final class WorkspaceMutation {

    /** Whether a missing workspace may be created. */
    public enum Creation {
        CREATE,
        REQUIRE_EXISTING
    }

    /**
     * What to check before opening the workspace.
     *
     * @param input an input file that must lie outside the workspace, or null
     * @param underLock checks to repeat once the lock is held and before the workspace is opened, or null
     */
    public record Target(Path workspace, Path input, Creation creation, Runnable underLock) {

        public Target {
            Objects.requireNonNull(workspace, "workspace");
            Objects.requireNonNull(creation, "creation");
        }

        public static Target existing(Path workspace) {
            return new Target(workspace, null, Creation.REQUIRE_EXISTING, null);
        }
    }

    /** A command body run under the lock with the opened, recovered store. */
    @FunctionalInterface
    public interface Body<S, T> {
        T run(S store, WorkspaceLock lock);
    }

    private final WorkspaceGuard guard;

    public WorkspaceMutation(WorkspaceGuard guard) {
        this.guard = guard;
    }

    /**
     * Runs one mutating command.
     *
     * @param open opens (and migrates) the workspace store; called only under the lock
     * @param recover removes abandoned staging work through the store
     */
    public <S extends AutoCloseable, T> T run(Target target, Function<Path, S> open, ToIntFunction<S> recover,
            Body<S, T> body) {
        if (target.input() != null) {
            guard.checkPaths(target.input(), target.workspace());
        } else {
            guard.checkWorkspace(target.workspace());
        }
        if (target.creation() == Creation.REQUIRE_EXISTING) {
            guard.requireExisting(target.workspace());
        }
        try (WorkspaceLock lock = guard.lock(target.workspace())) {
            if (target.underLock() != null) {
                target.underLock().run();
            }
            S store = open.apply(target.workspace());
            Throwable failure = null;
            try {
                recover.applyAsInt(store);
                lock.removeAbandonedTemporaryFiles();
                return body.run(store, lock);
            } catch (RuntimeException | Error e) {
                failure = e;
                throw e;
            } finally {
                close(store, failure);
            }
        }
    }

    private static void close(AutoCloseable store, Throwable failure) {
        try {
            store.close();
        } catch (Exception e) {
            if (failure != null) {
                failure.addSuppressed(e);
                return;
            }
            if (e instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("cannot close the workspace store", e);
        }
    }
}
