package com.github.denrzv.repertorytranslator.adapter.in.source.synthesis;

import com.github.denrzv.repertorytranslator.adapter.in.source.StrictText;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.domain.source.Field;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Streams one contracted table in rowid order. Each value's storage class is checked against the contract;
 * text is read as its raw bytes and decoded strictly, so invalid UTF-8 is an error and never a replacement.
 */
final class TableReader {

    /** Receives each record with its rowid and its fields in contract column order. */
    @FunctionalInterface
    interface RecordConsumer {
        void accept(long rowid, List<Field> fields);
    }

    private TableReader() {
    }

    static void read(Connection connection, SynthesisContract.Table table, RecordConsumer consumer)
            throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT rowid");
        for (SynthesisContract.Column column : table.columns()) {
            sql.append(", typeof(\"").append(column.name()).append("\"), ")
                    .append(column.allowsText() ? "CAST(\"" + column.name() + "\" AS BLOB)" : "\"" + column.name() + "\"");
        }
        sql.append(" FROM \"").append(table.name()).append("\" ORDER BY rowid");
        try (PreparedStatement statement = connection.prepareStatement(sql.toString());
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                long rowid = rows.getLong(1);
                List<Field> fields = new ArrayList<>(table.columns().size());
                int index = 2;
                for (SynthesisContract.Column column : table.columns()) {
                    fields.add(new Field(column.name(), value(rows, index, table, column, rowid)));
                    index += 2;
                }
                consumer.accept(rowid, fields);
            }
        }
    }

    private static TypedValue value(ResultSet rows, int index, SynthesisContract.Table table,
            SynthesisContract.Column column, long rowid) throws SQLException {
        String storageClass = rows.getString(index);
        String qualified = table.name() + "." + column.name();
        if (!column.storageClasses().contains(storageClass)) {
            throw new InputRejected(qualified + " has storage class " + storageClass + " at rowid " + rowid);
        }
        return switch (storageClass) {
            case SynthesisContract.NULL -> TypedValue.NULL;
            case SynthesisContract.INTEGER -> TypedValue.of(rows.getLong(index + 1));
            default -> {
                byte[] bytes = rows.getBytes(index + 1);
                String text = StrictText.decodeOrNull(bytes == null ? new byte[0] : bytes);
                if (text == null) {
                    throw new InputRejected(qualified + " at rowid " + rowid + " is not valid UTF-8");
                }
                yield TypedValue.ofText(text);
            }
        };
    }
}
