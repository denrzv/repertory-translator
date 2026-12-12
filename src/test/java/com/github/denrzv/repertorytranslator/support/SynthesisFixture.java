package com.github.denrzv.repertorytranslator.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** Builds the synthetic Synthesis fixture database from reviewable SQL text (design D12). */
public final class SynthesisFixture {

    public static final Path DIRECTORY = Path.of("src/test/resources/fixtures/synthesis");
    public static final String FILE_NAME = "synthesis.sqlite";

    private int pageSize = 4096;
    private int userVersion;
    private String encoding = "UTF-8";
    private final List<String> patches = new ArrayList<>();

    private SynthesisFixture() {
    }

    public static SynthesisFixture base() {
        return new SynthesisFixture();
    }

    public SynthesisFixture pageSize(int value) {
        pageSize = value;
        return this;
    }

    public SynthesisFixture userVersion(int value) {
        userVersion = value;
        return this;
    }

    public SynthesisFixture encoding(String value) {
        encoding = value;
        return this;
    }

    /** Applies {@code patches/<name>.sql} after the base script. */
    public SynthesisFixture patch(String name) {
        patches.add(name);
        return this;
    }

    /** Builds the database as {@code <directory>/synthesis.sqlite} and returns its path. */
    public Path buildIn(Path directory) {
        Path file = directory.resolve(FILE_NAME);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA page_size = " + pageSize);
            statement.execute("PRAGMA encoding = '" + encoding + "'");
            statement.execute("PRAGMA journal_mode = DELETE");
            for (String sql : statements(DIRECTORY.resolve("base.sql"))) {
                statement.execute(sql);
            }
            for (String patch : patches) {
                for (String sql : statements(DIRECTORY.resolve("patches").resolve(patch + ".sql"))) {
                    statement.execute(sql);
                }
            }
            statement.execute("PRAGMA user_version = " + userVersion);
        } catch (SQLException e) {
            throw new IllegalStateException("cannot build the Synthesis fixture", e);
        }
        return file;
    }

    /** Splits a script into statements that end with a semicolon at a line end; comment lines are skipped. */
    static List<String> statements(Path script) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        try {
            for (String line : Files.readAllLines(script, StandardCharsets.UTF_8)) {
                if (line.strip().startsWith("--")) {
                    continue;
                }
                current.append(line).append('\n');
                if (line.strip().endsWith(";")) {
                    statements.add(current.toString().strip());
                    current.setLength(0);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return statements;
    }
}
