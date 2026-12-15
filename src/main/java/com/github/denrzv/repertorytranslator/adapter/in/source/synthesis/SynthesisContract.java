package com.github.denrzv.repertorytranslator.adapter.in.source.synthesis;

import com.github.denrzv.repertorytranslator.adapter.in.source.SchemaContract;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The verified Synthesis schema contract, version 1 (design D4): allowlisted tables with their declared columns,
 * types, primary-key positions and the storage classes each column may hold. It is one immutable value.
 */
final class SynthesisContract {

    static final String INTEGER = SchemaContract.INTEGER;
    static final String TEXT = SchemaContract.TEXT;
    static final String NULL = SchemaContract.NULL;
    static final String INT_TYPE = SchemaContract.INT_TYPE;

    static final String CHAPTER = "chapter";
    static final String RUBRIC = "rubric";
    static final String RUBRIC_REMEDY = "rubric_remedy";
    static final String REMEDY = "remedy";
    static final String AUTHOR = "author";
    static final String NOTE = "note";
    static final String RUBRIC_IMAGE = "rubric_image";

    /** One contracted column: name, declared type, primary-key position (0 for none) and storage classes. */
    record Column(String name, String declaredType, int primaryKey, Set<String> storageClasses)
            implements SchemaContract.Column {

        @Override
        public boolean allowsText() {
            return storageClasses.contains(TEXT);
        }
    }

    /** One contracted table with its columns in source order. */
    record Table(String name, List<Column> columns) implements SchemaContract.Table {

        List<Column> columnsByName() {
            return columns.stream().sorted(Comparator.comparing(Column::name)).toList();
        }

        @Override
        public boolean rowidRequired() {
            return true;
        }
    }

    private static final Set<String> INT_ONLY = Set.of(INTEGER);
    private static final Set<String> INT_OR_NULL = Set.of(INTEGER, NULL);
    private static final Set<String> TEXT_ONLY = Set.of(TEXT);
    private static final Set<String> TEXT_OR_NULL = Set.of(TEXT, NULL);

    /** The contracted tables by name. */
    static final Map<String, Table> TABLES;

    static {
        Map<String, Table> tables = new TreeMap<>();
        add(tables, CHAPTER, new Column("id", INTEGER, 1, INT_ONLY), text("name", TEXT_ONLY),
                text("name_ru", TEXT_OR_NULL));
        add(tables, RUBRIC, integer("id", INT_ONLY), integer("parent_id", INT_OR_NULL), integer("chapter_id", INT_ONLY),
                integer("level", INT_ONLY), text(TEXT, TEXT_ONLY), text("see_also", TEXT_OR_NULL),
                integer("n_remedies", INT_ONLY), integer("n_children", INT_ONLY), text("text_ru", TEXT_OR_NULL),
                text("comment_ru", TEXT_OR_NULL), text("text_ru_source", TEXT_OR_NULL));
        add(tables, RUBRIC_REMEDY, integer("rubric_id", INT_ONLY), integer("remedy_code", INT_ONLY),
                integer("grade", INT_ONLY), integer("author_code", INT_ONLY), integer("flags", INT_ONLY));
        add(tables, REMEDY, new Column("code", INTEGER, 1, INT_ONLY), text("abbreviation", TEXT_OR_NULL),
                text("full_name", TEXT_OR_NULL), text("name_source", TEXT_OR_NULL));
        add(tables, AUTHOR, new Column("code", INTEGER, 1, INT_ONLY), text("tag", TEXT_OR_NULL),
                text("name_source", TEXT_OR_NULL));
        add(tables, NOTE, integer("rubric_id", INT_ONLY), integer("remedy_code", INT_OR_NULL),
                integer("grade", INT_OR_NULL), integer("author_code", INT_OR_NULL), integer("type", INT_ONLY),
                text(TEXT, TEXT_ONLY));
        add(tables, RUBRIC_IMAGE, integer("rubric_id", INT_ONLY), text("file", TEXT_ONLY));
        TABLES = java.util.Collections.unmodifiableMap(tables);
    }

    /** The reference tables, in name order. */
    static final List<String> REFERENCE_TABLES = List.of(AUTHOR, NOTE, REMEDY, RUBRIC_IMAGE);

    private SynthesisContract() {
    }

    private static Column integer(String name, Set<String> classes) {
        return new Column(name, INT_TYPE, 0, classes);
    }

    private static Column text(String name, Set<String> classes) {
        return new Column(name, TEXT, 0, classes);
    }

    private static void add(Map<String, Table> tables, String name, Column... columns) {
        tables.put(name, new Table(name, List.of(columns)));
    }

    static Table table(String name) {
        return TABLES.get(name);
    }

    /**
     * The schema fingerprint: {@code canon-v1} over the tables in name order, each with its columns in name order
     * as {@code (name, declared type in lower case, primary-key position, allowed storage classes)}.
     */
    static String fingerprint() {
        return fingerprintOf(TABLES);
    }

    /** The fingerprint of any table map in the contract's shape; used to compare a file's schema. */
    static String fingerprintOf(Map<String, Table> tables) {
        CanonicalEncoder encoder = CanonicalEncoder.sha256().text("synthesis-schema-v1").list(tables.size());
        for (Table table : new TreeMap<>(tables).values()) {
            List<Column> columns = table.columnsByName();
            encoder.list(2).text(table.name()).list(columns.size());
            for (Column column : columns) {
                encoder.list(4).text(column.name()).text(column.declaredType()).integer((long) column.primaryKey())
                        .textList(column.storageClasses().stream().sorted().toList());
            }
        }
        return encoder.hexDigest();
    }
}
