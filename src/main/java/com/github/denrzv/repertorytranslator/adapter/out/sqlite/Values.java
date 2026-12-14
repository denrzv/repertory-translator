package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.domain.accounting.MoneyRules;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

/** Binds and reads typed values, keeping each value's SQLite storage class. */
final class Values {

    private Values() {
    }

    /** Converts an exact amount to signed 64-bit scale-6 minor units for an {@code INTEGER} column. */
    static long moneyMinor(Money money) {
        return MoneyRules.toMinor(money);
    }

    /** Reconstructs an exact amount from a scale-6 minor-unit {@code INTEGER} column. */
    static Money money(long minorUnits, String currency) {
        return MoneyRules.fromMinor(minorUnits, currency);
    }

    static void bind(PreparedStatement statement, int index, TypedValue value) throws SQLException {
        switch (value) {
            case TypedValue.Null ignored -> statement.setNull(index, Types.NULL);
            case TypedValue.Int(long number) -> statement.setLong(index, number);
            case TypedValue.Text(String text) -> statement.setString(index, text);
        }
    }

    static void bind(PreparedStatement statement, int index, NativeId id) throws SQLException {
        bind(statement, index, id == null ? TypedValue.NULL : id.value());
    }

    static void bindLong(PreparedStatement statement, int index, Long value) throws SQLException {
        bind(statement, index, TypedValue.of(value));
    }

    /** Reads a column as a typed value from its storage class. */
    static TypedValue read(ResultSet rows, int column) throws SQLException {
        Object value = rows.getObject(column);
        return switch (value) {
            case null -> TypedValue.NULL;
            case Integer number -> TypedValue.of(number.longValue());
            case Long number -> TypedValue.of(number);
            case String text -> TypedValue.ofText(text);
            default -> throw new IllegalStateException("unexpected stored value type " + value.getClass().getSimpleName());
        };
    }

    /** Returns the digits of an INTEGER or the text of a TEXT value, as used in scope keys. */
    static String display(TypedValue value) {
        String text = value.textOrNull();
        return text != null ? text : value.toString();
    }

    static Long readLong(ResultSet rows, int column) throws SQLException {
        long value = rows.getLong(column);
        return rows.wasNull() ? null : value;
    }
}
