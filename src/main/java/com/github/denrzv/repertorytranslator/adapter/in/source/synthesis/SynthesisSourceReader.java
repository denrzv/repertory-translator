package com.github.denrzv.repertorytranslator.adapter.in.source.synthesis;

import com.github.denrzv.repertorytranslator.adapter.in.source.SchemaVerifier;
import com.github.denrzv.repertorytranslator.adapter.in.source.SqliteSourceFile;
import com.github.denrzv.repertorytranslator.adapter.in.source.TableReader;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.SourceDescription;
import com.github.denrzv.repertorytranslator.application.importing.SourceReader;
import com.github.denrzv.repertorytranslator.application.importing.SourceSink;
import com.github.denrzv.repertorytranslator.application.importing.TemporaryFiles;
import com.github.denrzv.repertorytranslator.domain.coverage.Scope;
import com.github.denrzv.repertorytranslator.domain.source.ChapterRecord;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Field;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.ReferenceRecord;
import com.github.denrzv.repertorytranslator.domain.source.RemedyLinkRecord;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.domain.source.RubricHierarchy;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import com.github.denrzv.repertorytranslator.domain.source.SuppliedLocalization;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads a Synthesis SQLite file (design D4). SQLite never opens the input: the adapter rejects sidecar files,
 * copies the input into a managed temporary file while hashing it, and opens only that copy, read-only and
 * immutable. Records stream in rowid order: chapters, rubrics, remedy links, then reference tables.
 */
public final class SynthesisSourceReader implements SourceReader {

    public static final String ADAPTER_ID = "synthesis";
    static final int ADAPTER_VERSION = 1;
    static final String SOURCE_LANGUAGE = "en";

    @Override
    public String adapterId() {
        return ADAPTER_ID;
    }

    @Override
    public int adapterVersion() {
        return ADAPTER_VERSION;
    }

    /** Looks for sidecar files beside the real file, so a symbolic link to a WAL-mode database is also rejected. */
    @Override
    public void checkSourceStable(Path input) {
        SqliteSourceFile.checkStable(input);
    }

    @Override
    public SourceDescription read(Path input, DatasetId dataset, TemporaryFiles temporaryFiles, SourceSink sink) {
        Path copy = temporaryFiles.create();
        try {
            String consumed = SqliteSourceFile.copy(input, copy);
            try (Connection connection = SqliteSourceFile.openImmutable(copy)) {
                SchemaVerifier.verify(connection, SynthesisContract.TABLES.values());
                stream(connection, sink);
            } catch (SQLException e) {
                throw new InputRejected("the source cannot be read as a Synthesis SQLite database", e);
            }
            return new SourceDescription(StructureKind.EXPLICIT_PARENT, SOURCE_LANGUAGE,
                    SynthesisContract.fingerprint(), consumed, Set.of(), 0);
        } finally {
            temporaryFiles.delete(copy);
        }
    }

    private static void stream(Connection connection, SourceSink sink) throws SQLException {
        TableReader.read(connection, SynthesisContract.table(SynthesisContract.CHAPTER),
                (rowid, fields) -> sink.chapter(chapter(rowid, fields)));
        TableReader.read(connection, SynthesisContract.table(SynthesisContract.RUBRIC),
                (rowid, fields) -> sink.rubric(rubric(rowid, fields)));
        TableReader.read(connection, SynthesisContract.table(SynthesisContract.RUBRIC_REMEDY),
                (rowid, fields) -> sink.remedyLink(link(rowid, fields)));
        for (String table : SynthesisContract.REFERENCE_TABLES) {
            TableReader.read(connection, SynthesisContract.table(table),
                    (rowid, fields) -> sink.reference(new ReferenceRecord(table, rowid, fields)));
        }
    }

    private static Map<String, TypedValue> byName(List<Field> fields) {
        Map<String, TypedValue> values = HashMap.newHashMap(fields.size());
        fields.forEach(field -> values.put(field.name(), field.value()));
        return values;
    }

    private static ChapterRecord chapter(long rowid, List<Field> fields) {
        Map<String, TypedValue> v = byName(fields);
        TypedValue id = v.get("id");
        return new ChapterRecord(rowid, new NativeId(id), v.get("name").textOrNull(), v.get("name_ru").textOrNull(),
                Scope.synthesisKey(id.longOrNull()), fields);
    }

    private static SourceRubric rubric(long rowid, List<Field> fields) {
        Map<String, TypedValue> v = byName(fields);
        TypedValue chapter = v.get("chapter_id");
        RubricHierarchy hierarchy = new RubricHierarchy(new NativeId(v.get("id")),
                NativeId.ofNullable(v.get("parent_id")), chapter, v.get("level").longOrNull(), null);
        SuppliedLocalization supplied = new SuppliedLocalization(v.get("text_ru").textOrNull(),
                v.get("comment_ru").textOrNull(), v.get("text_ru_source").textOrNull());
        return new SourceRubric(new RowKey("r" + rowid), rowid, hierarchy, v.get(SynthesisContract.TEXT).textOrNull(),
                supplied, Scope.synthesisKey(chapter.longOrNull()), fields);
    }

    private static RemedyLinkRecord link(long rowid, List<Field> fields) {
        Map<String, TypedValue> v = byName(fields);
        return new RemedyLinkRecord(rowid, new NativeId(v.get("rubric_id")), v.get("remedy_code"), v.get("grade"),
                v.get("author_code"), v.get("flags"), fields);
    }
}
