package com.github.denrzv.repertorytranslator.application.planning;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Wires the planning services over the real adapters for in-process tests on synthetic fixtures. */
final class Plans {

    static final String DATASET = "plan";
    static final Path TREE = Path.of("src/test/resources/planning/plan-tree.jsonl");
    static final Path PROFILE = Path.of("src/test/resources/planning/profile-full.json");
    static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Plans() {
    }

    static PlanService service() {
        return new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec());
    }

    static PlanQueryService queries() {
        return new PlanQueryService(TestMemory.STORAGE);
    }

    static void importTree(Path workspace) {
        TestImports.importFile("jsonl", DATASET, TREE, workspace);
    }

    /** A request builder with the defaults of the CLI. */
    static final class Request {

        String dataset = DATASET;
        boolean allScopes;
        List<String> chapters = List.of();
        List<String> subtrees = List.of();
        List<String> subtreeIds = List.of();
        List<String> rows = List.of();
        List<String> ids = List.of();
        List<String> terms = List.of();
        List<String> states = List.of();
        List<String> decisions = List.of();
        String mode;
        boolean memoryOnly;
        String priority;
        Integer batch;
        Long revision;
        Integer glossaryVersion;
        Path profile;
        String budget;
        String flatStrategy;

        PlanRequest build(Path workspace) {
            return new PlanRequest(dataset, null, new PlanRequest.Filters(allScopes, chapters, subtrees, subtreeIds,
                    rows, ids, terms, states, decisions), mode, memoryOnly, priority, batch, revision,
                    glossaryVersion, profile, budget, workspace, flatStrategy);
        }
    }

    static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }
}
