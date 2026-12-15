package com.github.denrzv.repertorytranslator.adapter.in.source;

import java.util.List;
import java.util.Set;

/**
 * The shape shared by verified SQLite source contracts: allowlisted tables with their columns, declared types,
 * primary-key positions, allowed storage classes and whether rowid access is required.
 */
public final class SchemaContract {

    public static final String INTEGER = "integer";
    public static final String TEXT = "text";
    public static final String NULL = "null";
    public static final String INT_TYPE = "int";

    /** One contracted column: name, declared type, primary-key position (0 for none) and storage classes. */
    public interface Column {

        String name();

        String declaredType();

        int primaryKey();

        Set<String> storageClasses();

        default boolean allowsText() {
            return storageClasses().contains(TEXT);
        }
    }

    /** One contracted table with its columns in contract order. */
    public interface Table {

        String name();

        List<? extends Column> columns();

        boolean rowidRequired();
    }

    private SchemaContract() {
    }
}
