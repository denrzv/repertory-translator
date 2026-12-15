package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.adapter.in.source.jsonl.JsonlSourceReader;
import com.github.denrzv.repertorytranslator.adapter.in.source.oorep.OorepSourceReader;
import com.github.denrzv.repertorytranslator.adapter.in.source.synthesis.SynthesisSourceReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.sqlite.SqliteWorkspaceStorage;
import com.github.denrzv.repertorytranslator.application.coverage.CoverageReport;
import com.github.denrzv.repertorytranslator.application.coverage.CoverageRequest;
import com.github.denrzv.repertorytranslator.application.coverage.CoverageService;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.ImportSnapshotService;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.importing.SourceReaders;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Wires the real adapters for in-process import and coverage tests, and reads workspace rows directly. */
public final class TestImports {

    public static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);

    private TestImports() {
    }

    public static ImportSnapshotService importService() {
        return new ImportSnapshotService(
                new SourceReaders(List.of(new JsonlSourceReader(), new SynthesisSourceReader(),
                        new OorepSourceReader())),
                new LocalWorkspaceGuard(), new SqliteWorkspaceStorage(CLOCK), InputFingerprinter.standard());
    }

    public static ImportResult importFile(String adapter, String dataset, Path input, Path workspace) {
        return importService().importSnapshot(new ImportRequest(adapter, dataset, input, workspace, null, null, null));
    }

    public static CoverageReport coverage(String dataset, Path workspace) {
        return new CoverageService(new SqliteWorkspaceStorage(CLOCK))
                .report(new CoverageRequest(dataset, null, workspace));
    }

    /** Runs a query on the workspace database and returns each row's columns joined by {@code |}. */
    public static List<String> rows(Path workspace, String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + workspace.resolve("workspace.sqlite").toUri().toString().replaceFirst("^file:///", "file:/") + "?mode=ro");
                Statement statement = connection.createStatement(); ResultSet r = statement.executeQuery(sql)) {
            int columns = r.getMetaData().getColumnCount();
            while (r.next()) {
                List<String> values = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    values.add(String.valueOf(r.getObject(i)));
                }
                rows.add(String.join("|", values));
            }
        }
        return rows;
    }

    /** Runs one statement on the workspace database outside the application, as damage or an older writer would. */
    public static void execute(Path workspace, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + workspace.resolve("workspace.sqlite"));
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** {@link #rows} for callers that cannot throw {@link SQLException}. */
    public static List<String> rowsUnchecked(Path workspace, String sql) {
        try {
            return rows(workspace, sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
