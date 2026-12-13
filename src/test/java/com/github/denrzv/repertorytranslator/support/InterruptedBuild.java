package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.sqlite.SqliteWorkspaceStorage;
import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.memory.BuildMemoryService;
import com.github.denrzv.repertorytranslator.application.memory.BuildRequest;
import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStorage;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStore;
import com.github.denrzv.repertorytranslator.application.memory.MemoryWriter;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceRule;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.EnumSet;
import java.util.Set;

/**
 * Test-only process that runs a real {@code memory build} (the production {@link BuildMemoryService}, workspace
 * lock, recovery and SQLite writer) and stops it right after its first committed batch, before publication: it
 * prints {@code READY} and blocks until it is killed. Arguments: the workspace, the dataset, and the rule,
 * {@code tm-evidence-v1} or {@link #TEST_RULE} (which flags every label {@code NO_CYRILLIC}).
 */
public final class InterruptedBuild {

    public static final String TEST_RULE = "test-rule-v2";

    private InterruptedBuild() {
    }

    public static void main(String[] args) {
        Path workspace = Path.of(args[0]);
        EvidenceRule rule = TEST_RULE.equals(args[2]) ? new FlagAll() : new EvidenceFlagger();
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        new BuildMemoryService(new WorkspaceMutation(new LocalWorkspaceGuard()),
                pausingAfterFirstBatch(new SqliteWorkspaceStorage(Clock.systemUTC()), out), rule)
                .build(new BuildRequest(args[1], null, false, workspace));
        throw new IllegalStateException("the build was expected to pause before publication");
    }

    /** A test rule version that flags every label. */
    private static final class FlagAll implements EvidenceRule {

        @Override
        public String version() {
            return TEST_RULE;
        }

        @Override
        public Set<EvidenceFlag> assess(String sourceText, String targetText, boolean quarantined) {
            return EnumSet.of(EvidenceFlag.NO_CYRILLIC);
        }
    }

    private static MemoryStorage pausingAfterFirstBatch(SqliteWorkspaceStorage storage, PrintStream out) {
        return new MemoryStorage() {
            @Override
            public MemoryStore openForWrite(Path workspace) {
                MemoryStore store = storage.openForWrite(workspace);
                return proxy(MemoryStore.class, store, (name, result) -> name.equals("writer")
                        ? proxy(MemoryWriter.class, (MemoryWriter) result, (flushed, ignored) -> {
                            if (flushed.equals("flush")) {
                                out.println("READY");
                                block();
                            }
                            return ignored;
                        })
                        : result);
            }

            @Override
            public MemoryQueries openForMemoryRead(Path workspace) {
                return storage.openForMemoryRead(workspace);
            }
        };
    }

    /** Wraps {@code delegate}; {@code after} sees each method name and result after the real call returned. */
    private static <T> T proxy(Class<T> type, T delegate, java.util.function.BiFunction<String, Object, Object> after) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (p, method, a) -> {
            Object result;
            try {
                result = method.invoke(delegate, a);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
            return after.apply(method.getName(), result);
        }));
    }

    private static void block() {
        try {
            System.in.transferTo(OutputStream.nullOutputStream());
            Thread.sleep(Long.MAX_VALUE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
