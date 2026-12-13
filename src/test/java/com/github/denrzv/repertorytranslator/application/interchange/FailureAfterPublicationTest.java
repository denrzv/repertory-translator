package com.github.denrzv.repertorytranslator.application.interchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.memory.BuildMemoryService;
import com.github.denrzv.repertorytranslator.application.memory.BuildRequest;
import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStorage;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStore;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code Published work survives a later failure}: a failure after the publishing transaction (such as rendering
 * the summary) is reported, but the published revision stays published and unchanged by the next commands.
 */
class FailureAfterPublicationTest {

    private static final String INJECTED = "injected after publication";

    @TempDir
    Path directory;

    /** A storage whose stores throw right after a successful publish. */
    private static MemoryStorage failingAfterPublish() {
        return new MemoryStorage() {
            @Override
            public MemoryStore openForWrite(Path workspace) {
                MemoryStore delegate = TestMemory.STORAGE.openForWrite(workspace);
                return (MemoryStore) Proxy.newProxyInstance(MemoryStore.class.getClassLoader(),
                        new Class<?>[] {MemoryStore.class}, (proxy, method, args) -> {
                            Object result;
                            try {
                                result = method.invoke(delegate, args);
                            } catch (InvocationTargetException e) {
                                throw e.getCause();
                            }
                            if (method.getName().equals("publish")) {
                                throw new IllegalStateException(INJECTED);
                            }
                            return result;
                        });
            }

            @Override
            public MemoryQueries openForMemoryRead(Path workspace) {
                return TestMemory.STORAGE.openForMemoryRead(workspace);
            }
        };
    }

    @Test
    void publishedImportAndBuildSurviveLaterCommands() throws SQLException {
        Path source = directory.resolve("source");
        TestMemory.importMemoryFixture("mem-flat", source);
        TestMemory.build("mem-flat", source);
        Path bundle = directory.resolve("flat.jsonl");
        TestMemory.export(source, bundle, null);
        Path ws = directory.resolve("ws");
        ImportMemoryService importer = new ImportMemoryService(TestMemory.mutation(), new LocalWorkspaceGuard(),
                failingAfterPublish(), TestMemory.BUNDLES, InputFingerprinter.standard());

        assertThatThrownBy(() -> importer.importBundle(new ImportMemoryRequest(bundle, null, ws)))
                .hasMessage(INJECTED);
        TestMemory.importMemoryFixture("mem-a", ws);
        BuildMemoryService builder = new BuildMemoryService(TestMemory.mutation(), failingAfterPublish(),
                new EvidenceFlagger());
        assertThatThrownBy(() -> builder.build(new BuildRequest("mem-a", null, false, ws))).hasMessage(INJECTED);

        String revisions = "SELECT * FROM memory_revision ORDER BY revision_id";
        String evidence = "SELECT * FROM memory_evidence ORDER BY evidence_id";
        List<String> published = TestImports.rows(ws, revisions);
        List<String> stored = TestImports.rows(ws, evidence);
        assertThat(TestImports.rows(ws, "SELECT kind || '|' || status FROM memory_revision ORDER BY revision_id"))
                .containsExactly("IMPORT|PUBLISHED", "BUILD|PUBLISHED");

        TestMemory.build("mem-a", ws);
        TestMemory.importBundle(bundle, ws, null);
        TestImports.importFile("jsonl", "demo", Path.of("src/test/resources/fixtures/jsonl/tree.jsonl"), ws);

        assertThat(TestImports.rows(ws, revisions)).isEqualTo(published);
        assertThat(TestImports.rows(ws, evidence)).isEqualTo(stored);
    }
}
