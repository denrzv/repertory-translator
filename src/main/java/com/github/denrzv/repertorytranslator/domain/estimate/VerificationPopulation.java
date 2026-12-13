package com.github.denrzv.repertorytranslator.domain.estimate;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The verification and repair counts of {@code estimate-v1} (design D6). The policy baseline is 2 %, at least 20,
 * at most 200, capped by the population, with every high-risk subject verified in addition and the baseline drawn
 * from the subjects that are not high-risk. Every rounding is up to an integer.
 */
public final class VerificationPopulation {

    public static final BigDecimal BASELINE_SHARE = new BigDecimal("0.02");
    public static final long BASELINE_MIN = 20;
    public static final long BASELINE_MAX = 200;

    /** The expected counts; any of them may be null when an assumption is missing. */
    public record Counts(long population, Long highRisk, long baselineTarget, Long baselineSample, Long verified,
            Long repaired, Long attempts) {
    }

    private VerificationPopulation() {
    }

    public static long baselineTarget(long population) {
        long share = ceil(BASELINE_SHARE.multiply(BigDecimal.valueOf(population)));
        return Math.min(BASELINE_MAX, Math.max(BASELINE_MIN, share));
    }

    /** The expected scenario. */
    public static Counts expected(long population, BigDecimal highRiskShare, BigDecimal repairShare,
            Integer maxRepairAttempts) {
        long target = baselineTarget(population);
        if (population == 0) {
            return new Counts(0, 0L, target, 0L, 0L, 0L, 0L);
        }
        Long highRisk = highRiskShare == null ? null
                : Math.min(population, ceil(highRiskShare.multiply(BigDecimal.valueOf(population))));
        Long sample = highRisk == null ? null : Math.min(target, population - highRisk);
        Long verified = highRisk == null ? null : highRisk + sample;
        Long repaired = verified == null || repairShare == null ? null
                : ceil(repairShare.multiply(BigDecimal.valueOf(verified)));
        return new Counts(population, highRisk, target, sample, verified, repaired, attempts(repaired,
                maxRepairAttempts));
    }

    /** The conservative scenario: every subject verified and repaired. */
    public static Counts conservative(long population, Integer maxRepairAttempts) {
        return new Counts(population, null, baselineTarget(population), null, population, population,
                attempts(population, maxRepairAttempts));
    }

    private static Long attempts(Long repaired, Integer maxRepairAttempts) {
        if (maxRepairAttempts != null && maxRepairAttempts == 0) {
            return 0L;
        }
        if (repaired != null && repaired == 0) {
            return 0L;
        }
        return repaired == null || maxRepairAttempts == null ? null : Math.multiplyExact(repaired, (long) maxRepairAttempts);
    }

    static long ceil(BigDecimal value) {
        return value.setScale(0, RoundingMode.CEILING).longValueExact();
    }
}
