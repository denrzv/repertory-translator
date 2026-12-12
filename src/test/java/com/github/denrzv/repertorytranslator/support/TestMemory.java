package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.sqlite.SqliteWorkspaceStorage;
import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.memory.BuildMemoryService;
import com.github.denrzv.repertorytranslator.application.memory.BuildRequest;
import com.github.denrzv.repertorytranslator.application.memory.BuildResult;
import com.github.denrzv.repertorytranslator.application.memory.DecisionResult;
import com.github.denrzv.repertorytranslator.application.memory.EvidenceDecisionService;
import com.github.denrzv.repertorytranslator.application.memory.EvidencePolicyService;
import com.github.denrzv.repertorytranslator.application.memory.LookupReport;
import com.github.denrzv.repertorytranslator.application.memory.LookupRequest;
import com.github.denrzv.repertorytranslator.application.memory.LookupRow;
import com.github.denrzv.repertorytranslator.application.memory.LookupService;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStatusService;
import com.github.denrzv.repertorytranslator.application.memory.PolicyVersion;
import com.github.denrzv.repertorytranslator.application.memory.StatusReport;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceRule;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Wires the real adapters for in-process memory tests. */
public final class TestMemory {

    public static final SqliteWorkspaceStorage STORAGE = new SqliteWorkspaceStorage(TestImports.CLOCK);
    public static final Path MEMORY = Path.of("src/test/resources/memory");

    private TestMemory() {
    }

    public static WorkspaceMutation mutation() {
        return new WorkspaceMutation(new LocalWorkspaceGuard());
    }

    /** Imports {@code src/test/resources/memory/<dataset>.jsonl} with the given rights options. */
    public static ImportResult importMemoryFixture(String dataset, Path workspace, String... rights) {
        return TestImports.importService().importSnapshot(new ImportRequest("jsonl", dataset,
                MEMORY.resolve(dataset + ".jsonl"), workspace, null, null, List.of(rights)));
    }

    public static BuildResult build(String dataset, Path workspace) {
        return build(dataset, null, false, workspace, new EvidenceFlagger());
    }

    public static BuildResult build(String dataset, String snapshot, boolean allScopes, Path workspace,
            EvidenceRule rule) {
        return new BuildMemoryService(mutation(), STORAGE, rule)
                .build(new BuildRequest(dataset, snapshot, allScopes, workspace));
    }

    /** Looks up rows and returns them with the report. */
    public static Lookup lookup(LookupRequest request) {
        List<LookupRow> rows = new ArrayList<>();
        LookupReport report = new LookupService(STORAGE).lookup(request, rows::add);
        return new Lookup(report, rows);
    }

    /** Looks up the gap rows of the default scope at the latest revision. */
    public static Lookup lookup(String dataset, Path workspace) {
        return lookup(new LookupRequest(dataset, null, null, false, false, List.of(), workspace));
    }

    /** Looks up all rows of the default scope at the latest revision. */
    public static Lookup lookupAll(String dataset, Path workspace) {
        return lookup(new LookupRequest(dataset, null, null, true, false, List.of(), workspace));
    }

    public static DecisionResult decide(DecisionKind kind, String evidenceId, String reason, boolean preview,
            Path workspace) {
        return new EvidenceDecisionService(mutation(), STORAGE)
                .decide(new EvidenceDecisionService.Request(kind, evidenceId, reason, preview, workspace));
    }

    public static PolicyVersion setPolicy(String dataset, String reason, Path workspace, String... caps) {
        return new EvidencePolicyService(mutation(), STORAGE)
                .set(new EvidencePolicyService.SetRequest(dataset, List.of(caps), reason, workspace));
    }

    public static StatusReport status(Path workspace) {
        return new MemoryStatusService(STORAGE).status(workspace);
    }

    /** A lookup report with its rows. */
    public record Lookup(LookupReport report, List<LookupRow> rows) {

        public Map<String, LookupRow> byRowKey() {
            return rows.stream().collect(Collectors.toMap(LookupRow::rowKey, Function.identity()));
        }

        public LookupRow row(String rowKey) {
            return rows.stream().filter(r -> r.rowKey().equals(rowKey)).findFirst().orElseThrow(
                    () -> new AssertionError("row " + rowKey + " was not looked up"));
        }
    }
}
