package com.github.denrzv.repertorytranslator.application.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotCounts;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The synthetic memory fixtures import with the expected counts (task 3.1). */
class MemoryFixturesTest {

    @TempDir
    Path workspace;

    @ParameterizedTest
    @CsvSource({"mem-a, 26, 0", "mem-b, 8, 0", "mem-de, 4, 0", "mem-flat, 4, 0", "mem-segments, 4, 0"})
    void fixtureImports(String dataset, long rows, long quarantined) {
        SnapshotCounts counts = TestMemory.importMemoryFixture(dataset, workspace).snapshot().counts();
        assertThat(counts.rubrics()).isEqualTo(rows);
        assertThat(counts.quarantined().rows()).isEqualTo(quarantined);
    }
}
