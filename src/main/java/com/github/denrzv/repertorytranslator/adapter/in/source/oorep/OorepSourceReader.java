package com.github.denrzv.repertorytranslator.adapter.in.source.oorep;

import com.github.denrzv.repertorytranslator.adapter.in.source.SchemaVerifier;
import com.github.denrzv.repertorytranslator.adapter.in.source.SqliteSourceFile;
import com.github.denrzv.repertorytranslator.adapter.in.source.TableReader;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.SourceDescription;
import com.github.denrzv.repertorytranslator.application.importing.SourceReader;
import com.github.denrzv.repertorytranslator.application.importing.SourceSink;
import com.github.denrzv.repertorytranslator.application.importing.TemporaryFiles;
import com.github.denrzv.repertorytranslator.domain.coverage.Scope;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads one OOREP repertory from the read-only SQLite projection (M9). SQLite never opens the input: a private
 * copy is opened read-only and immutable, the allowlisted schema is verified, and only metadata, info, rubric,
 * rubricremedy and remedy are queried. Rubric paths stay whole, repeated links are kept, and references stay
 * untranslatable.
 */
public final class OorepSourceReader implements SourceReader {

    public static final String ADAPTER_ID = "oorep";
    static final int ADAPTER_VERSION = 1;
    static final String LANGUAGE_ENGLISH = "en";
    static final String LANGUAGE_GERMAN = "de";
    static final String SCHEMA_VERSION_KEY = "schema_version";
    static final String SCHEMA_VERSION_VALUE = "1";

    private static final String NO_REPERTORY = "the source has no repertory ";
    private static final String SEVERAL_REPERTORIES = "the source has several repertories ";

    private record Row(long rowid, List<Field> fields) {
    }

    @Override
    public String adapterId() {
        return ADAPTER_ID;
    }

    @Override
    public int adapterVersion() {
        return ADAPTER_VERSION;
    }

    @Override
    public void checkSourceStable(Path input) {
        SqliteSourceFile.checkStable(input);
    }

    @Override
    public SourceDescription read(Path input, DatasetId dataset, TemporaryFiles temporaryFiles, SourceSink sink) {
        Path copy = temporaryFiles.create();
        try {
            String consumed = SqliteSourceFile.copy(input, copy);
            String language;
            try (Connection connection = SqliteSourceFile.openImmutable(copy)) {
                SchemaVerifier.verify(connection, OorepContract.TABLES.values());
                language = stream(connection, dataset, sink);
            } catch (SQLException e) {
                throw new InputRejected("the source cannot be read as an OOREP SQLite database", e);
            }
            return new SourceDescription(StructureKind.FLAT_PATH, language, OorepContract.fingerprint(), consumed,
                    Set.of(), 0);
        } finally {
            temporaryFiles.delete(copy);
        }
    }

    private static String stream(Connection connection, DatasetId dataset, SourceSink sink) throws SQLException {
        List<Row> metadata = readMetadata(connection);
        Row info = selectedInfo(connection, dataset);
        String language = sourceLanguage(info);
        streamRubrics(connection, dataset, sink);
        streamLinks(connection, dataset, sink);
        streamReferences(connection, sink, info, metadata);
        return language;
    }

    private static List<Row> readMetadata(Connection connection) throws SQLException {
        List<Row> metadata = new ArrayList<>();
        TableReader.read(connection, OorepContract.table(OorepContract.METADATA),
                (rowid, fields) -> metadata.add(new Row(rowid, fields)));
        boolean schemaVersionFound = false;
        for (Row row : metadata) {
            Map<String, TypedValue> values = byName(row.fields());
            if (SCHEMA_VERSION_KEY.equals(values.get(OorepContract.KEY).textOrNull())) {
                if (!SCHEMA_VERSION_VALUE.equals(values.get(OorepContract.VALUE).textOrNull())) {
                    throw schemaVersionRejected();
                }
                schemaVersionFound = true;
            }
        }
        if (!schemaVersionFound) {
            throw schemaVersionRejected();
        }
        return metadata;
    }

    private static InputRejected schemaVersionRejected() {
        return new InputRejected("schema drift: metadata.schema_version is not 1");
    }

    private static Row selectedInfo(Connection connection, DatasetId dataset) throws SQLException {
        List<Row> matches = new ArrayList<>();
        TableReader.read(connection, OorepContract.table(OorepContract.INFO), (rowid, fields) -> {
            if (dataset.value().equals(byName(fields).get(OorepContract.ABBREV).textOrNull())) {
                matches.add(new Row(rowid, fields));
            }
        });
        if (matches.isEmpty()) {
            throw new InputRejected(NO_REPERTORY + dataset.value());
        }
        if (matches.size() > 1) {
            throw new InputRejected(SEVERAL_REPERTORIES + dataset.value());
        }
        return matches.getFirst();
    }

    private static String sourceLanguage(Row info) {
        String language = byName(info.fields()).get(OorepContract.LANGUAG).textOrNull();
        if (!LANGUAGE_ENGLISH.equals(language) && !LANGUAGE_GERMAN.equals(language)) {
            throw new InputRejected("info.languag must be en or de");
        }
        return language;
    }

    private static void streamRubrics(Connection connection, DatasetId dataset, SourceSink sink)
            throws SQLException {
        TableReader.read(connection, OorepContract.table(OorepContract.RUBRIC), (rowid, fields) -> {
            Map<String, TypedValue> values = byName(fields);
            if (!dataset.value().equals(values.get(OorepContract.ABBREV).textOrNull())) {
                return;
            }
            String fullpath = values.get(OorepContract.FULLPATH).textOrNull();
            if (fullpath == null || fullpath.isBlank()) {
                throw new InputRejected("rubric.fullpath is blank at rowid " + rowid);
            }
            RubricHierarchy hierarchy = new RubricHierarchy(new NativeId(values.get(OorepContract.ID)), null,
                    values.get(OorepContract.CHAPTERID), null, null);
            sink.rubric(new SourceRubric(new RowKey("r" + rowid), rowid, hierarchy, fullpath,
                    SuppliedLocalization.NONE, Scope.ALL, fields));
        });
    }

    private static void streamLinks(Connection connection, DatasetId dataset, SourceSink sink) throws SQLException {
        TableReader.read(connection, OorepContract.table(OorepContract.RUBRIC_REMEDY), (rowid, fields) -> {
            Map<String, TypedValue> values = byName(fields);
            if (!dataset.value().equals(values.get(OorepContract.ABBREV).textOrNull())) {
                return;
            }
            sink.remedyLink(new RemedyLinkRecord(rowid, new NativeId(values.get(OorepContract.RUBRICID)),
                    values.get(OorepContract.REMEDYID), values.get(OorepContract.WEIGHT), TypedValue.NULL,
                    TypedValue.NULL, fields));
        });
    }

    private static void streamReferences(Connection connection, SourceSink sink, Row info, List<Row> metadata)
            throws SQLException {
        TableReader.read(connection, OorepContract.table(OorepContract.REMEDY),
                (rowid, fields) -> sink.reference(new ReferenceRecord(OorepContract.REMEDY, rowid, fields)));
        sink.reference(new ReferenceRecord(OorepContract.INFO, info.rowid(), info.fields()));
        for (Row row : metadata) {
            sink.reference(new ReferenceRecord(OorepContract.METADATA, row.rowid(), row.fields()));
        }
    }

    private static Map<String, TypedValue> byName(List<Field> fields) {
        Map<String, TypedValue> values = HashMap.newHashMap(fields.size());
        fields.forEach(field -> values.put(field.name(), field.value()));
        return values;
    }
}
