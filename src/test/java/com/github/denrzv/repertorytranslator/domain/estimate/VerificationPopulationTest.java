package com.github.denrzv.repertorytranslator.domain.estimate;

import static com.github.denrzv.repertorytranslator.domain.estimate.Profiles.d;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class VerificationPopulationTest {

    /** Every row of the design D6 table: N, highRiskShare, H, B, S, V. */
    @ParameterizedTest
    @CsvSource({"0,0.5,0,20,0,0", "1,0,0,20,1,1", "10,0.1,1,20,9,10", "300,0,0,20,20,20", "50,1,50,20,0,50",
        "1000,0.99,990,20,10,1000", "55318,0,0,200,200,200", "55318,0.1,5532,200,200,5732"})
    void expectedCounts(long n, String share, long h, long b, long s, long v) {
        VerificationPopulation.Counts counts = VerificationPopulation.expected(n, d(share), d("0"), 0);
        assertThat(counts.highRisk()).isEqualTo(h);
        assertThat(counts.baselineTarget()).isEqualTo(b);
        assertThat(counts.baselineSample()).isEqualTo(s);
        assertThat(counts.verified()).isEqualTo(v);
    }

    @Test
    void repairCounts() {
        // V 5,732; R = ceil(0.05 × 5,732) = ceil(286.6) = 287; A = 287 × 2 = 574.
        VerificationPopulation.Counts counts = VerificationPopulation.expected(55_318, d("0.1"), d("0.05"), 2);
        assertThat(counts.repaired()).isEqualTo(287);
        assertThat(counts.attempts()).isEqualTo(574);
        VerificationPopulation.Counts conservative = VerificationPopulation.conservative(55_318, 2);
        assertThat(conservative.verified()).isEqualTo(55_318);
        assertThat(conservative.repaired()).isEqualTo(55_318);
        assertThat(conservative.attempts()).isEqualTo(110_636);
    }

    @Test
    void missingAssumptionsAndEmptyPopulation() {
        VerificationPopulation.Counts unknown = VerificationPopulation.expected(10, null, null, null);
        assertThat(unknown.verified()).isNull();
        assertThat(unknown.attempts()).isNull();
        assertThat(VerificationPopulation.expected(10, d("0"), null, 0).attempts()).isZero();
        VerificationPopulation.Counts empty = VerificationPopulation.expected(0, null, null, null);
        assertThat(empty.verified()).isZero();
        assertThat(empty.repaired()).isZero();
        assertThat(empty.attempts()).isZero();
    }
}
