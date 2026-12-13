package com.github.denrzv.repertorytranslator.application.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.sqlite.SqliteWorkspaceStorage;
import com.github.denrzv.repertorytranslator.domain.coverage.Scope;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Field;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.domain.source.RubricHierarchy;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import com.github.denrzv.repertorytranslator.domain.source.SuppliedLocalization;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImportSnapshotServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);
    private static final String DEMO = "demo";
    private static final String FAKE = "fake";

    @TempDir
    Path root;

    private Path input;
    private Path workspace;

    /** A reader that ignores the file content apart from hashing it, and yields two fixed rubrics. */
    private static final class FakeReader implements SourceReader {
        Consumer<Path> afterRead = path -> { };
        Consumer<Path> stability = path -> { };
        String consumedOverride;

        @Override
        public String adapterId() {
            return FAKE;
        }

        @Override
        public int adapterVersion() {
            return 1;
        }

        @Override
        public void checkSourceStable(Path input) {
            stability.accept(input);
        }

        @Override
        public SourceDescription read(Path input, DatasetId dataset, TemporaryFiles temporaryFiles, SourceSink sink) {
            Path copy = temporaryFiles.create();
            assertThat(copy).exists();
            sink.rubric(rubric("a", 1, "1", null));
            sink.rubric(rubric("b", 2, "2", "1"));
            String consumed = InputFingerprinter.standard().fingerprint(input).sha256();
            afterRead.accept(input);
            return new SourceDescription(StructureKind.EXPLICIT_PARENT, "en", "e".repeat(64),
                    consumedOverride == null ? consumed : consumedOverride, Set.of(), 0);
        }

        private static SourceRubric rubric(String key, long position, String id, String parent) {
            return new SourceRubric(new RowKey(key), position, new RubricHierarchy(new NativeId(TypedValue.ofText(id)),
                    parent == null ? null : new NativeId(TypedValue.ofText(parent)), null, null, null), "text-" + key,
                    SuppliedLocalization.NONE, Scope.ALL, List.of(new Field("rubricId", TypedValue.ofText(id))));
        }
    }

    private final FakeReader reader = new FakeReader();

    @BeforeEach
    void setUp() throws IOException {
        Path data = Files.createDirectory(root.resolve("data"));
        input = Files.writeString(data.resolve("input.bin"), "bytes-1", StandardCharsets.UTF_8);
        workspace = root.resolve("ws");
    }

    private ImportSnapshotService service(InputFingerprinter fingerprinter) {
        return new ImportSnapshotService(new SourceReaders(List.of(reader)), new LocalWorkspaceGuard(),
                new SqliteWorkspaceStorage(CLOCK), fingerprinter);
    }

    private ImportResult importInput(Path file, Path ws, List<String> rights) {
        return service(InputFingerprinter.standard())
                .importSnapshot(new ImportRequest(FAKE, DEMO, file, ws, null, null, rights));
    }

    private ImportResult importInput() {
        return importInput(input, workspace, List.of());
    }

    private long count(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + workspace.resolve("workspace.sqlite"));
                Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private void assertNothingStaged() throws SQLException, IOException {
        assertThat(count("SELECT count(*) FROM dataset_snapshot WHERE status = 'STAGING'")).isZero();
        assertThat(count("SELECT count(*) FROM source_rubric WHERE snapshot_id NOT IN"
                + " (SELECT snapshot_id FROM dataset_snapshot WHERE status = 'PUBLISHED')")).isZero();
        try (Stream<Path> tmp = Files.list(workspace.resolve("tmp"))) {
            assertThat(tmp).isEmpty();
        }
    }

    /** Wraps the standard fingerprinter and lets a test change the result of a given call. */
    private static InputFingerprinter changingOnCall(int call, UnaryOperator<Fingerprint> change) {
        AtomicInteger calls = new AtomicInteger();
        return path -> {
            Fingerprint real = InputFingerprinter.standard().fingerprint(path);
            return calls.incrementAndGet() == call ? change.apply(real) : real;
        };
    }

    @Test
    void importPublishesAndIdenticalReimportIsAlreadyRegistered() throws SQLException, IOException {
        ImportResult first = importInput();
        ImportResult second = importInput();

        assertThat(first.status()).isEqualTo(ImportResult.Status.IMPORTED);
        assertThat(first.snapshot().counts().rubrics()).isEqualTo(2);
        assertThat(second.status()).isEqualTo(ImportResult.Status.ALREADY_REGISTERED);
        assertThat(second.snapshot()).isEqualTo(first.snapshot());
        assertThat(count("SELECT count(*) FROM dataset_snapshot")).isEqualTo(1);
        assertNothingStaged();
    }

    @Test
    void reimportWithChangedRightsIsInvalidAndKeepsRecordedRights() {
        importInput();

        assertThatThrownBy(() -> importInput(input, workspace, List.of("redistribution=permitted")))
                .isInstanceOf(InvalidRequest.class).hasMessageContaining("cannot be changed by re-import");
        assertThat(importInput().snapshot().registration().rights().redistribution())
                .isEqualTo(RightsDecision.UNKNOWN);
    }

    @Test
    void changedDigestAfterReadingRejectsWithNothingPublished() throws SQLException, IOException {
        ImportSnapshotService service = service(changingOnCall(2,
                f -> new Fingerprint("0".repeat(64), f.size(), f.fileKey(), f.lastModified())));

        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest(FAKE, DEMO, input, workspace, null, null,
                null))).isInstanceOf(InputRejected.class).hasMessage("the source changed during import");
        assertThat(count("SELECT count(*) FROM dataset_snapshot")).isZero();
        assertNothingStaged();
    }

    @Test
    void consumedBytesDigestMismatchRejects() throws SQLException, IOException {
        reader.consumedOverride = "9".repeat(64);

        assertThatThrownBy(this::importInput).isInstanceOf(InputRejected.class).hasMessageContaining("changed");
        assertNothingStaged();
    }

    @Test
    void inputReplacedByRenameDuringReadingRejects() throws SQLException, IOException {
        reader.afterRead = path -> {
            try {
                Path other = Files.writeString(path.resolveSibling("other.bin"), "bytes-1");
                Files.move(other, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        assertThatThrownBy(this::importInput).isInstanceOf(InputRejected.class).hasMessageContaining("changed");
        assertNothingStaged();
    }

    @Test
    void stabilityFailureAfterReadingLeavesNothing() throws SQLException, IOException {
        AtomicInteger checks = new AtomicInteger();
        reader.stability = path -> {
            if (checks.incrementAndGet() == 3) {
                throw new InputRejected("the source is not a stable snapshot");
            }
        };

        assertThatThrownBy(this::importInput).isInstanceOf(InputRejected.class).hasMessageContaining("stable");
        assertThat(checks).hasValue(3);
        assertThat(count("SELECT count(*) FROM dataset_snapshot")).isZero();
        assertNothingStaged();
    }

    @Test
    void alreadyRegisteredPathRunsStabilityChecks() throws SQLException {
        importInput();
        reader.stability = path -> {
            throw new InputRejected("the source is not a stable snapshot");
        };

        assertThatThrownBy(this::importInput).isInstanceOf(InputRejected.class).hasMessageContaining("stable");
        assertThat(count("SELECT count(*) FROM dataset_snapshot")).isEqualTo(1);
    }

    @Test
    void alreadyRegisteredPathTakesSecondFullFingerprint() throws SQLException {
        importInput();
        ImportSnapshotService service = service(changingOnCall(2,
                f -> new Fingerprint(f.sha256(), f.size(), f.fileKey(), f.lastModified().plusSeconds(1))));

        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest(FAKE, DEMO, input, workspace, null, null,
                null))).isInstanceOf(InputRejected.class).hasMessage("the source changed during import");
        assertThat(count("SELECT count(*) FROM dataset_snapshot")).isEqualTo(1);
    }

    @Test
    void leftoverStagingAndTemporaryFileAreRemovedByNextImport() throws IOException, SQLException {
        importInput();
        Path stale = Files.writeString(workspace.resolve("tmp").resolve(
                "import-11111111-1111-1111-1111-111111111111.sqlite"), "stale");
        try (SnapshotStore store = new SqliteWorkspaceStorage(CLOCK).openForImport(workspace)) {
            var ref = new com.github.denrzv.repertorytranslator.domain.source.SnapshotRef(new DatasetId(DEMO), FAKE, 1,
                    "7".repeat(64));
            long id = store.createStaging(ref, new SnapshotInfo.Input("7".repeat(64), 1, "x"),
                    new Registration(null, null, com.github.denrzv.repertorytranslator.domain.source.Rights.DEFAULT));
            store.writer(id).rubric(FakeReader.rubric("z", 1, "9", null));
            store.writer(id).flush();
        }

        importInput();

        assertThat(stale).doesNotExist();
        assertNothingStaged();
        assertThat(count("SELECT count(*) FROM dataset_snapshot")).isEqualTo(1);
    }

    @Test
    void storedFileNameHasNoDirectory() throws SQLException {
        ImportResult result = importInput();

        assertThat(result.snapshot().input().fileName()).isEqualTo("input.bin");
        assertThat(count("SELECT count(*) FROM dataset_snapshot WHERE input_file_name LIKE '%/%'")).isZero();
    }

    @Test
    void contentDigestIgnoresInputDigestRegistrationAndFileName() throws IOException {
        Path otherBytes = Files.writeString(root.resolve("data").resolve("renamed.bin"), "different bytes");
        ImportResult a = importInput();
        ImportResult b = importInput(otherBytes, workspace, List.of());
        ImportResult c = service(InputFingerprinter.standard()).importSnapshot(new ImportRequest(FAKE, DEMO, input,
                root.resolve("ws2"), "edition-2", "license", List.of("external-processing=permitted")));

        assertThat(b.snapshot().ref()).isNotEqualTo(a.snapshot().ref());
        assertThat(b.snapshot().source().contentDigest()).isEqualTo(a.snapshot().source().contentDigest());
        assertThat(c.snapshot().source().contentDigest()).isEqualTo(a.snapshot().source().contentDigest());
    }

    @Test
    void invalidDatasetAndRightsAreInvalidRequestsThatCreateNothing() {
        ImportSnapshotService service = service(InputFingerprinter.standard());

        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest(FAKE, "Bad ID", input, workspace, null, null,
                null))).isInstanceOf(InvalidRequest.class).hasMessageContaining("dataset ID");
        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest(FAKE, DEMO, input, workspace, null, null,
                List.of("resale=yes")))).isInstanceOf(InvalidRequest.class);
        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest("nope", DEMO, input, workspace, null, null,
                null))).isInstanceOf(InvalidRequest.class).hasMessageContaining("unknown adapter");
        assertThat(workspace).doesNotExist();
    }

    /** Delegates to the real store; a test can make publish or the read-back after it fail. */
    private static final class FaultyStore implements SnapshotStore {
        private final SnapshotStore delegate;
        boolean failAfterPublishCommit;
        boolean failReadBackAfterPublish;
        boolean published;
        final List<Long> discarded = new java.util.ArrayList<>();
        final List<Throwable> discardFailures = new java.util.ArrayList<>();

        FaultyStore(SnapshotStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public int removeAbandonedStaging() {
            return delegate.removeAbandonedStaging();
        }

        @Override
        public java.util.Optional<SnapshotInfo> findPublished(
                com.github.denrzv.repertorytranslator.domain.source.SnapshotRef ref) {
            if (published && failReadBackAfterPublish) {
                throw new IllegalStateException("simulated failure after publication");
            }
            return delegate.findPublished(ref);
        }

        @Override
        public long createStaging(com.github.denrzv.repertorytranslator.domain.source.SnapshotRef ref,
                SnapshotInfo.Input input, Registration registration) {
            return delegate.createStaging(ref, input, registration);
        }

        @Override
        public StagingWriter writer(long snapshotId) {
            return delegate.writer(snapshotId);
        }

        @Override
        public String contentDigest(long snapshotId, ContentHeader header) {
            return delegate.contentDigest(snapshotId, header);
        }

        @Override
        public java.util.Optional<MemoryReconciliation> stageEvidenceReconciliation(long snapshotId,
                com.github.denrzv.repertorytranslator.domain.source.SnapshotRef ref, String sourceLanguage,
                com.github.denrzv.repertorytranslator.domain.source.Rights rights) {
            return delegate.stageEvidenceReconciliation(snapshotId, ref, sourceLanguage, rights);
        }

        @Override
        public void discardMemoryRevision(long revision) {
            delegate.discardMemoryRevision(revision);
        }

        @Override
        public void publish(long snapshotId, SourceDescription description, String contentDigest,
                SnapshotCounts counts, java.util.Optional<MemoryReconciliation> reconciliation) {
            delegate.publish(snapshotId, description, contentDigest, counts, reconciliation);
            published = true;
            if (failAfterPublishCommit) {
                throw new IllegalStateException("simulated failure after the publish commit");
            }
        }

        @Override
        public void discard(long snapshotId) {
            discarded.add(snapshotId);
            try {
                delegate.discard(snapshotId);
            } catch (RuntimeException e) {
                discardFailures.add(e);
                throw e;
            }
        }

        @Override
        public void close() {
            delegate.close();
        }
    }

    private ImportSnapshotService serviceWith(FaultyStore[] holder, java.util.function.Consumer<FaultyStore> setup) {
        SqliteWorkspaceStorage real = new SqliteWorkspaceStorage(CLOCK);
        SnapshotStoreFactory factory = ws -> {
            FaultyStore store = new FaultyStore(real.openForImport(ws));
            setup.accept(store);
            holder[0] = store;
            return store;
        };
        return new ImportSnapshotService(new SourceReaders(List.of(reader)), new LocalWorkspaceGuard(), factory,
                InputFingerprinter.standard());
    }

    private List<String> publishedState() throws SQLException {
        List<String> state = new java.util.ArrayList<>();
        for (String sql : List.of("SELECT count(*) FROM dataset_snapshot WHERE status = 'PUBLISHED'",
                "SELECT count(*) FROM dataset_snapshot WHERE status = 'STAGING'",
                "SELECT count(*) FROM source_rubric", "SELECT count(*) FROM rubric_path",
                "SELECT count(*) FROM dataset")) {
            state.add(sql + " = " + count(sql));
        }
        return state;
    }

    @Test
    void failureAfterPublicationNeverDiscardsThePublishedSnapshot() throws SQLException {
        FaultyStore[] store = new FaultyStore[1];
        ImportSnapshotService service = serviceWith(store, s -> s.failReadBackAfterPublish = true);

        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest(FAKE, DEMO, input, workspace, null, null,
                null))).isInstanceOf(IllegalStateException.class).hasMessageContaining("after publication");

        assertThat(store[0].published).isTrue();
        assertThat(store[0].discarded).isEmpty();
        assertThat(publishedState()).containsExactly(
                "SELECT count(*) FROM dataset_snapshot WHERE status = 'PUBLISHED' = 1",
                "SELECT count(*) FROM dataset_snapshot WHERE status = 'STAGING' = 0",
                "SELECT count(*) FROM source_rubric = 2", "SELECT count(*) FROM rubric_path = 2",
                "SELECT count(*) FROM dataset = 1");
        assertThat(importInput().status()).isEqualTo(ImportResult.Status.ALREADY_REGISTERED);
    }

    @Test
    void ambiguousPublishFailureCannotDeleteACommittedSnapshot() throws SQLException {
        FaultyStore[] store = new FaultyStore[1];
        ImportSnapshotService service = serviceWith(store, s -> s.failAfterPublishCommit = true);

        assertThatThrownBy(() -> service.importSnapshot(new ImportRequest(FAKE, DEMO, input, workspace, null, null,
                null))).isInstanceOf(IllegalStateException.class).hasMessageContaining("after the publish commit")
                .satisfies(e -> assertThat(e.getSuppressed()).singleElement().satisfies(
                        s -> assertThat(s).hasMessageContaining("refusing to discard")));

        assertThat(store[0].discarded).hasSize(1);
        assertThat(store[0].discardFailures).hasSize(1);
        assertThat(publishedState()).containsExactly(
                "SELECT count(*) FROM dataset_snapshot WHERE status = 'PUBLISHED' = 1",
                "SELECT count(*) FROM dataset_snapshot WHERE status = 'STAGING' = 0",
                "SELECT count(*) FROM source_rubric = 2", "SELECT count(*) FROM rubric_path = 2",
                "SELECT count(*) FROM dataset = 1");
    }

    @Test
    void symbolicLinkRetargetedDuringImportRejects() throws IOException, SQLException {
        Path link = Files.createSymbolicLink(root.resolve("data").resolve("link.bin"), input);
        Path twin = Files.writeString(root.resolve("data").resolve("twin.bin"), "bytes-1");
        reader.afterRead = path -> {
            try {
                Files.delete(link);
                Files.createSymbolicLink(link, twin);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        assertThatThrownBy(() -> importInput(link, workspace, List.of())).isInstanceOf(InputRejected.class)
                .hasMessage("the source changed during import");
        assertNothingStaged();
        assertThat(count("SELECT count(*) FROM dataset_snapshot")).isZero();
    }

    @Test
    void symbolicLinkInputIsReadThroughItsRealPathAndKeepsTheSuppliedFileName() throws IOException {
        Path link = Files.createSymbolicLink(root.resolve("data").resolve("link.bin"), input);
        List<Path> seen = new java.util.ArrayList<>();
        reader.stability = seen::add;

        ImportResult result = importInput(link, workspace, List.of());

        assertThat(result.status()).isEqualTo(ImportResult.Status.IMPORTED);
        assertThat(result.snapshot().input().fileName()).isEqualTo("link.bin");
        assertThat(seen).isNotEmpty().allSatisfy(p -> assertThat(p).isEqualTo(input.toRealPath()));
    }
}
