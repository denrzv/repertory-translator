package com.github.denrzv.repertorytranslator.adapter.in.source;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Checks the private copy against a contract: encoding, quick integrity check, then each allowlisted table's
 * rowid status and its exact column names, declared types and primary-key positions, with generated and hidden
 * columns rejected. Column order is not compared, and objects outside the allowlist are never read.
 */
public final class SchemaVerifier {

    static final String DRIFT = "schema drift: ";

    private SchemaVerifier() {
    }

    public static void verify(Connection connection, Collection<? extends SchemaContract.Table> tables)
            throws SQLException {
        try (Statement statement = connection.createStatement()) {
            String encoding = single(statement, "PRAGMA encoding");
            if (!"UTF-8".equalsIgnoreCase(encoding)) {
                throw new InputRejected("the source text encoding is " + encoding + ", expected UTF-8");
            }
            if (!"ok".equals(single(statement, "PRAGMA quick_check"))) {
                throw new InputRejected("the source failed the SQLite quick integrity check");
            }
        }
        for (SchemaContract.Table table : tables) {
            verifyTable(connection, table);
        }
    }

    private static void verifyTable(Connection connection, SchemaContract.Table table) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT wr FROM pragma_table_list WHERE schema = 'main' AND type = 'table' AND name = ?")) {
            statement.setString(1, table.name());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new InputRejected(DRIFT + "missing table " + table.name());
                }
                if (table.rowidRequired() && rows.getInt(1) != 0) {
                    throw new InputRejected(DRIFT + table.name() + " is a WITHOUT ROWID table");
                }
            }
        }
        Map<String, ActualColumn> actual = new HashMap<>();
        // table_xinfo, unlike table_info, also lists generated and hidden columns. A generated column can shadow
        // the physical rowid, which is the row locator and source position, so any such column is drift.
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT name, type, pk, hidden FROM pragma_table_xinfo(?)")) {
            statement.setString(1, table.name());
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    if (rows.getInt(4) != 0) {
                        throw new InputRejected(DRIFT + table.name() + "." + rows.getString(1)
                                + " is a generated or hidden column");
                    }
                    actual.put(rows.getString(1), new ActualColumn(rows.getString(2).strip()
                            .toLowerCase(Locale.ROOT), rows.getInt(3)));
                }
            }
        }
        for (SchemaContract.Column expected : table.columns()) {
            ActualColumn found = actual.remove(expected.name());
            String qualified = table.name() + "." + expected.name();
            if (found == null) {
                throw new InputRejected(DRIFT + "missing column " + qualified);
            }
            if (!found.declaredType().equals(expected.declaredType())) {
                throw new InputRejected(DRIFT + qualified + " is declared " + found.declaredType() + ", expected "
                        + expected.declaredType());
            }
            if (found.primaryKey() != expected.primaryKey()) {
                throw new InputRejected(DRIFT + "changed primary key at " + qualified);
            }
        }
        if (!actual.isEmpty()) {
            throw new InputRejected(DRIFT + "unexpected column " + table.name() + "."
                    + actual.keySet().stream().sorted().findFirst().orElseThrow());
        }
    }

    private static String single(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getString(1) : null;
        }
    }

    private record ActualColumn(String declaredType, int primaryKey) {
    }
}
