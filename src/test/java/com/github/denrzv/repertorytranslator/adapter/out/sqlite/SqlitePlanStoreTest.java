package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanQueryService;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.planning.PlanStore;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** V004, staged plan writes, staging invisibility and recovery (design D8). */
class SqlitePlanStoreTest {

    private static final List<String> PLAN_TABLES = List.of("translation_plan", "translation_unit",
            "effective_input", "plan_item");
    private static final List<String> MEMORY_TABLES = List.of("memory_revision", "memory_evidence",
            "memory_evidence_key", "glossary_version", "glossary_entry");
    private static final Path TREE = Path.of("src/test/resources/planning/plan-tree.jsonl");
    private static final String PLAN = "plan";
    private static final String PLAN_COUNT = "SELECT count(*) FROM translation_plan";
    private static final String ITEM_COUNT = "SELECT count(*) FROM plan_item";

    @TempDir
    Path workspace;

    private final PlanService service = new PlanService(TestMemory.mutation(), TestMemory.STORAGE,
            new JsonProfileReader(), new JsonReportCodec());
    private final PlanQueryService queries = new PlanQueryService(TestMemory.STORAGE);

    private PlanRequest request(String dataset, List<String> rows) {
        return new PlanRequest(dataset, null, new PlanRequest.Filters(false, List.of(), List.of(), List.of(), rows,
                List.of(), List.of(), List.of(), List.of()), null, false, null, null, null, null, null, null,
                workspace);
    }

    @Test
    void v004AppliesToAnM2WorkspaceWithoutChangingMemory() throws SQLException {
        TestMemory.importMemoryFixture("mem-a", workspace);
        TestMemory.build("mem-a", workspace);
        for (String table : List.of("plan_item", "effective_input", "translation_unit", "translation_plan")) {
            TestImports.execute(workspace, "DROP TABLE " + table);
        }
        TestImports.execute(workspace, "DELETE FROM schema_migration WHERE version = 4");
        List<String> before = dump(MEMORY_TABLES);
        assertThatThrownBy(() -> queries.list(workspace)).hasMessageContaining("needs migration 4")
                .hasMessageContaining("plan create");

        TestMemory.STORAGE.openForWrite(workspace).close();

        assertThat(dump(MEMORY_TABLES)).isEqualTo(before);
        assertThat(TestImports.rows(workspace, "SELECT version || ':' || name || ':' || length(sha256)"
                + " FROM schema_migration WHERE version = 4")).containsExactly("4:translation_planning:64");
        assertThat(TestImports.rows(workspace, PLAN_COUNT)).containsExactly("0");
        assertThat(TestImports.rows(workspace, "PRAGMA foreign_key_check")).isEmpty();
    }

    @Test
    void stagingPlanIsInvisibleAndRecoveredByAnotherMutatingCommand() throws SQLException {
        TestImports.importFile("jsonl", PLAN, TREE, workspace);
        PlanService.Created kept = service.create(request(PLAN, List.of()));
        PlanService.Created abandoned = service.create(request(PLAN, List.of("b1")));
        TestImports.execute(workspace, "UPDATE translation_plan SET status = 'STAGING' WHERE plan_id = "
                + abandoned.planId());
        List<String> keptRows = dump(List.of("translation_plan", "translation_unit", "effective_input"));
        keptRows.removeIf(r -> r.startsWith("translation_plan|" + abandoned.planId() + "|"));
        long units = count("SELECT count(*) FROM translation_unit");

        assertThat(queries.list(workspace)).extracting(p -> p.planId()).containsExactly(kept.planId());
        assertThatThrownBy(() -> queries.show(abandoned.planId(), workspace)).isInstanceOf(InvalidRequest.class);

        TestMemory.build(PLAN, workspace);

        assertThat(TestImports.rows(workspace, PLAN_COUNT)).containsExactly("1");
        assertThat(count(ITEM_COUNT)).isEqualTo(kept.plan().items());
        assertThat(count("SELECT count(*) FROM translation_unit")).as("units are never deleted").isEqualTo(units);
        assertThat(dump(List.of("translation_plan", "translation_unit", "effective_input"))).isEqualTo(keptRows);
    }

    @Test
    void largePlanIsWrittenInBatchesAndRepeatedCreationAddsNothing() throws IOException, SQLException {
        int children = PlanStore.BATCH_SIZE + 3;
        Path input = workspace.resolveSibling(workspace.getFileName() + "-large.jsonl");
        try (Writer out = Files.newBufferedWriter(input, StandardCharsets.UTF_8)) {
            out.write(row("root", "0", null, "Root") + "\n");
            for (int i = 1; i <= children; i++) {
                out.write(row("r" + i, Integer.toString(i), "0", "child " + i) + "\n");
            }
        }
        TestImports.importFile("jsonl", "large", input, workspace);
        PlanService.Created created = service.create(request("large", List.of()));

        assertThat(created.plan().items()).isEqualTo(children + 1L);
        assertThat(count(ITEM_COUNT)).isEqualTo(children + 1L);
        assertThat(count("SELECT max(position) FROM plan_item")).isEqualTo(children + 1L);
        List<String> before = dump(PLAN_TABLES);

        PlanService.Created again = service.create(request("large", List.of()));
        assertThat(again.status()).isEqualTo(PlanService.ALREADY_PLANNED);
        assertThat(dump(PLAN_TABLES)).isEqualTo(before);
        Files.delete(input);
    }

    private static String row(String key, String id, String parent, String text) {
        return "{\"datasetId\": \"large\", \"rowKey\": \"" + key + "\", \"rubricId\": \"" + id + "\""
                + (parent == null ? "" : ", \"parentId\": \"" + parent + "\"")
                + ", \"structure\": \"EXPLICIT_PARENT\", \"sourceLanguage\": \"en\", \"sourceText\": \"" + text
                + "\"}";
    }

    private long count(String sql) throws SQLException {
        return Long.parseLong(TestImports.rows(workspace, sql).getFirst());
    }

    private List<String> dump(List<String> tables) throws SQLException {
        List<String> rows = new ArrayList<>();
        for (String table : tables) {
            TestImports.rows(workspace, "SELECT * FROM " + table + " ORDER BY rowid")
                    .forEach(r -> rows.add(table + "|" + r));
        }
        return rows;
    }
}
