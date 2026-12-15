package com.github.denrzv.repertorytranslator.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/** Builds a synthetic OOREP-shaped SQLite projection with JDBC in tests; no real repertory rows. */
public final class OorepFixture {

    public static final String FILE_NAME = "repertory.sqlite";
    public static final String PUBLICUM = "publicum";
    public static final String KENT_DE = "kent-de";
    public static final String HEAD_PATH = "Head (Head, Pain)";
    public static final String SLEEP_PATH = "Sleep (Sleep)";

    private record RubricRow(long id, long chapterId, String fullpath) {
    }

    private record LinkRow(long rubricId, long remedyId, long weight, long chapterId) {
    }

    private String schemaVersion = "1";
    private boolean extraRubricColumn;
    private boolean reorderedRemedyColumns;
    private String languageAbbrev;
    private String languageValue;
    private boolean duplicatePublicumInfo;
    private final List<RubricRow> extraRubrics = new ArrayList<>();
    private final List<LinkRow> extraLinks = new ArrayList<>();

    private OorepFixture() {
    }

    public static OorepFixture base() {
        return new OorepFixture();
    }

    public OorepFixture schemaVersion(String value) {
        schemaVersion = value;
        return this;
    }

    public OorepFixture extraRubricColumn() {
        extraRubricColumn = true;
        return this;
    }

    public OorepFixture reorderRemedyColumns() {
        reorderedRemedyColumns = true;
        return this;
    }

    public OorepFixture language(String abbrev, String value) {
        languageAbbrev = abbrev;
        languageValue = value;
        return this;
    }

    public OorepFixture duplicatePublicumInfo() {
        duplicatePublicumInfo = true;
        return this;
    }

    public OorepFixture addPublicumRubric(long id, long chapterId, String fullpath) {
        extraRubrics.add(new RubricRow(id, chapterId, fullpath));
        return this;
    }

    public OorepFixture addPublicumLink(long rubricId, long remedyId, long weight, long chapterId) {
        extraLinks.add(new LinkRow(rubricId, remedyId, weight, chapterId));
        return this;
    }

    /** Builds the database as {@code <directory>/repertory.sqlite} and returns its path. */
    public Path buildIn(Path directory) {
        Path file = directory.resolve(FILE_NAME);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA page_size = 4096");
            statement.execute("PRAGMA encoding = 'UTF-8'");
            statement.execute("PRAGMA journal_mode = DELETE");
            createSchema(statement);
            if (extraRubricColumn) {
                statement.execute("ALTER TABLE rubric ADD COLUMN extra_note TEXT");
            }
            insertBase(connection, statement);
            insertVariants(connection);
            addUnreadTables(statement);
        } catch (SQLException e) {
            throw new IllegalStateException("cannot build the OOREP fixture", e);
        }
        return file;
    }

    private void createSchema(Statement statement) throws SQLException {
        statement.execute("CREATE TABLE metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
        statement.execute("CREATE TABLE info (abbrev TEXT, title TEXT, languag TEXT, authorlastname TEXT,"
                + " authorfirstname TEXT, yearr INTEGER, publisher TEXT, license TEXT, edition TEXT, access TEXT,"
                + " displaytitle TEXT)");
        statement.execute("CREATE TABLE rubric (abbrev TEXT, id INTEGER, mother INTEGER, ismother INTEGER,"
                + " chapterid INTEGER, fullpath TEXT, path TEXT, textt TEXT)");
        statement.execute("CREATE TABLE rubricremedy (abbrev TEXT, rubricid INTEGER, remedyid INTEGER,"
                + " weight INTEGER, chapterid INTEGER)");
        if (reorderedRemedyColumns) {
            statement.execute("CREATE TABLE remedy (nameabbrev TEXT, id INTEGER, namealt TEXT, namelong TEXT)");
        } else {
            statement.execute("CREATE TABLE remedy (id INTEGER, nameabbrev TEXT, namelong TEXT, namealt TEXT)");
        }
    }

    private void insertBase(Connection connection, Statement statement) throws SQLException {
        insertMetadata(connection, "schema_version", schemaVersion);
        insertMetadata(connection, "generator", "synthetic-fixture");
        insertInfo(connection, PUBLICUM, "Synthetic Publicum", "en", "Author", "One", 2026);
        insertInfo(connection, KENT_DE, "Synthetic Kent", "de", "Author", "Two", 2025);
        insertRemedy(connection, 1, "A", "Alpha synthetic", "Alpha alt");
        insertRemedy(connection, 2, "B", "Beta synthetic", null);
        insertRemedy(connection, 3, "C", "Gamma synthetic", "Gamma alt");
        insertRubric(connection, PUBLICUM, 1, 3, HEAD_PATH);
        insertRubric(connection, KENT_DE, 50, -1, "Kopf (Kopf, Schmerz)");
        insertRubric(connection, PUBLICUM, 2, 3, HEAD_PATH);
        insertRubric(connection, PUBLICUM, 0, -1, SLEEP_PATH);
        insertLink(connection, PUBLICUM, 1, 1, 2, -1);
        insertLink(connection, PUBLICUM, 1, 1, 2, -1);
        insertLink(connection, PUBLICUM, 2, 2, 3, -1);
        insertLink(connection, PUBLICUM, 999, 1, 1, -1);
        insertLink(connection, KENT_DE, 50, 1, 2, -1);
        insertLink(connection, PUBLICUM, 0, 3, 1, -1);
        if (languageAbbrev != null) {
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE info SET languag = ? WHERE abbrev = ?")) {
                update.setString(1, languageValue);
                update.setString(2, languageAbbrev);
                update.executeUpdate();
            }
        }
        statement.execute("CREATE INDEX idx_rubric_abbrev ON rubric (abbrev)");
    }

    private void insertVariants(Connection connection) throws SQLException {
        if (duplicatePublicumInfo) {
            insertInfo(connection, PUBLICUM, "Synthetic Publicum Copy", "en", "Author", "Three", 2024);
        }
        for (RubricRow row : extraRubrics) {
            insertRubric(connection, PUBLICUM, row.id(), row.chapterId(), row.fullpath());
        }
        for (LinkRow row : extraLinks) {
            insertLink(connection, PUBLICUM, row.rubricId(), row.remedyId(), row.weight(), row.chapterId());
        }
    }

    private static void addUnreadTables(Statement statement) throws SQLException {
        statement.execute("CREATE VIRTUAL TABLE rubric_search USING fts5(fullpath)");
        statement.execute("INSERT INTO rubric_search (fullpath) VALUES ('synthetic search row')");
        statement.execute("CREATE TABLE mm_notes (id INTEGER, note TEXT)");
        statement.execute("INSERT INTO mm_notes VALUES (1, 'synthetic materia medica row')");
        statement.execute("CREATE TABLE mm_remedy_notes (id INTEGER, body TEXT)");
        statement.execute("INSERT INTO mm_remedy_notes VALUES (1, 'synthetic materia medica remedy row')");
        statement.execute("ANALYZE");
    }

    private static void insertMetadata(Connection connection, String key, String value) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO metadata (key, value) VALUES (?, ?)")) {
            insert.setString(1, key);
            insert.setString(2, value);
            insert.executeUpdate();
        }
    }

    private static void insertInfo(Connection connection, String abbrev, String title, String language,
            String authorLast, String authorFirst, int year) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO info (abbrev, title, languag, authorlastname, authorfirstname, yearr, publisher,"
                        + " license, edition, access, displaytitle) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            insert.setString(1, abbrev);
            insert.setString(2, title);
            insert.setString(3, language);
            insert.setString(4, authorLast);
            insert.setString(5, authorFirst);
            insert.setInt(6, year);
            insert.setString(7, "Synthetic Publisher");
            insert.setString(8, "Synthetic license reference");
            insert.setString(9, "1");
            insert.setString(10, "synthetic-access");
            insert.setString(11, title);
            insert.executeUpdate();
        }
    }

    private static void insertRemedy(Connection connection, long id, String abbrev, String longName, String alt)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO remedy (id, nameabbrev, namelong, namealt) VALUES (?, ?, ?, ?)")) {
            insert.setLong(1, id);
            insert.setString(2, abbrev);
            insert.setString(3, longName);
            if (alt == null) {
                insert.setNull(4, Types.NULL);
            } else {
                insert.setString(4, alt);
            }
            insert.executeUpdate();
        }
    }

    private static void insertRubric(Connection connection, String abbrev, long id, long chapterId, String fullpath)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO rubric (abbrev, id, mother, ismother, chapterid, fullpath, path, textt)"
                        + " VALUES (?, ?, NULL, NULL, ?, ?, NULL, NULL)")) {
            insert.setString(1, abbrev);
            insert.setLong(2, id);
            insert.setLong(3, chapterId);
            if (fullpath == null) {
                insert.setNull(4, Types.NULL);
            } else {
                insert.setString(4, fullpath);
            }
            insert.executeUpdate();
        }
    }

    private static void insertLink(Connection connection, String abbrev, long rubricId, long remedyId, long weight,
            long chapterId) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO rubricremedy (abbrev, rubricid, remedyid, weight, chapterid) VALUES (?, ?, ?, ?, ?)")) {
            insert.setString(1, abbrev);
            insert.setLong(2, rubricId);
            insert.setLong(3, remedyId);
            insert.setLong(4, weight);
            insert.setLong(5, chapterId);
            insert.executeUpdate();
        }
    }
}
