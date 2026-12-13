package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.adapter.out.sqlite.SqliteWorkspaceStorage;
import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.planning.PlanQueries;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.planning.PlanStorage;
import com.github.denrzv.repertorytranslator.application.planning.PlanStore;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;

/**
 * Test-only process that runs a real {@code plan create} (the production {@link PlanService}, workspace lock,
 * recovery and SQLite plan store) and stops it right after its first committed item batch, before publication: it
 * prints {@code READY} and blocks until it is killed. Arguments: the workspace and the dataset.
 */
public final class InterruptedPlan {

    private InterruptedPlan() {
    }

    public static void main(String[] args) {
        Path workspace = Path.of(args[0]);
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        PlanService service = new PlanService(new WorkspaceMutation(new LocalWorkspaceGuard()),
                pausingAfterFirstBatch(new SqliteWorkspaceStorage(Clock.systemUTC()), out), new JsonProfileReader(),
                new JsonReportCodec());
        service.create(new PlanRequest(args[1], null, PlanRequest.Filters.none(false), null, false, null, null, null,
                null, null, null, workspace));
        throw new IllegalStateException("plan create was expected to pause before publication");
    }

    private static PlanStorage pausingAfterFirstBatch(SqliteWorkspaceStorage storage, PrintStream out) {
        return new PlanStorage() {
            @Override
            public PlanStore openPlanForWrite(Path workspace) {
                PlanStore store = storage.openPlanForWrite(workspace);
                return PlanStore.class.cast(Proxy.newProxyInstance(PlanStore.class.getClassLoader(),
                        new Class<?>[] {PlanStore.class}, (p, method, a) -> {
                            Object result;
                            try {
                                result = method.invoke(store, a);
                            } catch (InvocationTargetException e) {
                                throw e.getCause();
                            }
                            if (method.getName().equals("writeItems")) {
                                out.println("READY");
                                block();
                            }
                            return result;
                        }));
            }

            @Override
            public PlanQueries openPlanForRead(Path workspace) {
                return storage.openPlanForRead(workspace);
            }
        };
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
