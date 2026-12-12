package com.github.denrzv.repertorytranslator.adapter.in.source.synthesis;

import static com.github.denrzv.repertorytranslator.support.TestImports.importFile;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.application.importing.ImportResult;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotCounts;
import com.github.denrzv.repertorytranslator.support.SynthesisFixture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Golden counts and the content digest of the Synthesis fixture, documented in {@code fixtures/README.md}. */
class SynthesisGoldenTest {

    static final String CONTENT_DIGEST = "e3097578e0732ab95c23f2d3888f899d5e22c98b24d7cbba3134c6bdd8b706c1";
    private static final String DEMO = "demo";

    @TempDir
    Path dir;

    private ImportResult build(String name, SynthesisFixture fixture, Path workspace) throws IOException {
        Path input = fixture.buildIn(Files.createDirectory(dir.resolve(name)));
        return importFile(SynthesisSourceReader.ADAPTER_ID, DEMO, input, workspace);
    }

    @Test
    void goldenCountsAndDigestAreStableAcrossBuilds() throws IOException {
        ImportResult first = build("one", SynthesisFixture.base(), dir.resolve("ws1"));
        ImportResult second = build("two", SynthesisFixture.base(), dir.resolve("ws2"));

        SnapshotCounts counts = first.snapshot().counts();
        assertThat(counts.rubrics()).isEqualTo(16);
        assertThat(counts.chapters()).isEqualTo(4);
        assertThat(counts.remedyLinks()).isEqualTo(7);
        assertThat(counts.references()).isEqualTo(8);
        assertThat(counts.anomaliesByType()).isEqualTo(Map.of("DUPLICATE_NATIVE_ID", 1L, "LEVEL_MISMATCH", 1L,
                "CHAPTER_MISMATCH", 1L, "AMBIGUOUS_REFERENCE", 1L, "MISSING_REFERENCE", 1L, "GRADE_OUT_OF_RANGE", 1L));
        assertThat(counts.quarantined()).isEqualTo(new SnapshotCounts.Quarantined(6, 3));
        assertThat(first.snapshot().source().contentDigest()).isEqualTo(CONTENT_DIGEST);
        assertThat(second.snapshot().source().contentDigest()).isEqualTo(CONTENT_DIGEST);
    }

    @Test
    void differentFileBytesKeepTheContentDigest() throws IOException {
        Path workspace = dir.resolve("ws");
        ImportResult small = build("small", SynthesisFixture.base(), workspace);
        ImportResult large = build("large", SynthesisFixture.base().pageSize(8192).userVersion(7), workspace);

        assertThat(large.status()).isEqualTo(ImportResult.Status.IMPORTED);
        assertThat(large.snapshot().input().sha256()).isNotEqualTo(small.snapshot().input().sha256());
        assertThat(large.snapshot().ref()).isNotEqualTo(small.snapshot().ref());
        assertThat(large.snapshot().source().contentDigest()).isEqualTo(small.snapshot().source().contentDigest());
    }
}
