package com.github.denrzv.repertorytranslator.adapter.in.source.oorep;

import com.github.denrzv.repertorytranslator.adapter.in.source.SchemaContract;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The verified OOREP SQLite contract, version 1 (design decision 2): the allowlisted tables with their declared
 * columns, types, primary-key positions and allowed storage classes.
 */
final class OorepContract {

    static final String SCHEMA_FINGERPRINT = "oorep-schema-v1";

    static final String METADATA = "metadata";
    static final String INFO = "info";
    static final String RUBRIC = "rubric";
    static final String RUBRIC_REMEDY = "rubricremedy";
    static final String REMEDY = "remedy";

    static final String ABBREV = "abbrev";
    static final String KEY = "key";
    static final String VALUE = "value";
    static final String LANGUAG = "languag";
    static final String ID = "id";
    static final String CHAPTERID = "chapterid";
    static final String FULLPATH = "fullpath";
    static final String RUBRICID = "rubricid";
    static final String REMEDYID = "remedyid";
    static final String WEIGHT = "weight";

    /** One contracted column. */
    record Column(String name, String declaredType, int primaryKey, Set<String> storageClasses)
            implements SchemaContract.Column {
    }

    /** One contracted rowid table. */
    record Table(String name, List<Column> columns) implements SchemaContract.Table {

        @Override
        public boolean rowidRequired() {
            return true;
        }
    }

    private static final Set<String> INT_ONLY = Set.of(SchemaContract.INTEGER);
    private static final Set<String> INT_OR_NULL = Set.of(SchemaContract.INTEGER, SchemaContract.NULL);
    private static final Set<String> TEXT_ONLY = Set.of(SchemaContract.TEXT);
    private static final Set<String> TEXT_OR_NULL = Set.of(SchemaContract.TEXT, SchemaContract.NULL);

    /** The contracted tables by name. */
    static final Map<String, Table> TABLES;

    static {
        Map<String, Table> tables = new TreeMap<>();
        add(tables, METADATA, new Column(KEY, SchemaContract.TEXT, 1, TEXT_ONLY),
                new Column(VALUE, SchemaContract.TEXT, 0, TEXT_ONLY));
        add(tables, INFO, text("abbrev", TEXT_OR_NULL), text("title", TEXT_OR_NULL), text(LANGUAG, TEXT_OR_NULL),
                text("authorlastname", TEXT_OR_NULL), text("authorfirstname", TEXT_OR_NULL),
                integer("yearr", INT_OR_NULL), text("publisher", TEXT_OR_NULL), text("license", TEXT_OR_NULL),
                text("edition", TEXT_OR_NULL), text("access", TEXT_OR_NULL), text("displaytitle", TEXT_OR_NULL));
        add(tables, RUBRIC, text(ABBREV, TEXT_OR_NULL), integer(ID, INT_ONLY), integer("mother", INT_OR_NULL),
                integer("ismother", INT_OR_NULL), integer(CHAPTERID, INT_ONLY), text(FULLPATH, TEXT_OR_NULL),
                text("path", TEXT_OR_NULL), text("textt", TEXT_OR_NULL));
        add(tables, RUBRIC_REMEDY, text(ABBREV, TEXT_OR_NULL), integer(RUBRICID, INT_ONLY),
                integer(REMEDYID, INT_ONLY), integer(WEIGHT, INT_ONLY), integer(CHAPTERID, INT_ONLY));
        add(tables, REMEDY, integer(ID, INT_ONLY), text("nameabbrev", TEXT_OR_NULL),
                text("namelong", TEXT_OR_NULL), text("namealt", TEXT_OR_NULL));
        TABLES = Collections.unmodifiableMap(tables);
    }

    private OorepContract() {
    }

    private static Column integer(String name, Set<String> classes) {
        return new Column(name, SchemaContract.INTEGER, 0, classes);
    }

    private static Column text(String name, Set<String> classes) {
        return new Column(name, SchemaContract.TEXT, 0, classes);
    }

    private static void add(Map<String, Table> tables, String name, Column... columns) {
        tables.put(name, new Table(name, List.of(columns)));
    }

    static Table table(String name) {
        return TABLES.get(name);
    }

    static String fingerprint() {
        return SCHEMA_FINGERPRINT;
    }
}
