package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryService;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.PlanContextLoader;
import com.github.denrzv.repertorytranslator.application.provider.PlanDispatchContext;
import com.github.denrzv.repertorytranslator.application.provider.ProviderQueries;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import java.nio.file.Path;
import java.util.List;

/** Synthetic workspaces and stored plans for the provider tests. */
public final class ProviderPlans {

    public static final String DATASET = "plan";
    public static final Path TREE = Path.of("src/test/resources/planning/plan-tree.jsonl");
    public static final Path EXAMPLE_PROFILE = Path.of("examples/estimate-profile.example.json");
    public static final String PERMITTED = "external-processing=permitted";

    private ProviderPlans() {
    }

    /** A stored plan: its ID and digest. */
    public record Stored(long planId, String digest) {
    }

    public static void importTree(Path workspace, String... rights) {
        TestImports.importService().importSnapshot(new ImportRequest("jsonl", DATASET, TREE, workspace, null, null,
                List.of(rights)));
    }

    public static PlanService plans() {
        return new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec());
    }

    public static Stored create(String dataset, Path workspace, Path profile, boolean memoryOnly) {
        PlanService.Created created = plans().create(new PlanRequest(dataset, null, new PlanRequest.Filters(false,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()), null,
                memoryOnly, null, null, null, null, profile, null, workspace));
        return new Stored(created.planId(), created.plan().digest());
    }

    public static Stored create(String dataset, Path workspace, Path profile) {
        return create(dataset, workspace, profile, false);
    }

    public static GlossaryEntry approve(Path workspace, String source, String target) {
        return new GlossaryService(TestMemory.mutation(), TestMemory.STORAGE).approve(new GlossaryService
                .ApproveRequest("en", "ru", source, target, null, null, null, workspace));
    }

    public static void retire(Path workspace, String entryId) {
        new GlossaryService(TestMemory.mutation(), TestMemory.STORAGE).retire(entryId, "test", workspace);
    }

    public static PlanDispatchContext context(Path workspace, long planId) {
        try (ProviderQueries queries = TestMemory.STORAGE.openProviderForRead(workspace)) {
            return new PlanContextLoader(new JsonProfileReader()).load(queries, planId).orElseThrow();
        }
    }
}
