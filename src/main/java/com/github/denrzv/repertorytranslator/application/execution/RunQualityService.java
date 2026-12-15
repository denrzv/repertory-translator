package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.quality.QualityFlag;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Read-only advisory quality-flag report over the reviewed successful candidates of one run. */
public final class RunQualityService {

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 20;
    public static final String NOTICE = "Quality flags are advisory heuristics; an empty flag list does not mean the"
            + " translation was verified.";

    /** One flagged candidate in the bounded sample. */
    public record Sample(long candidateId, List<QualityFlag> flags) {

        public Sample {
            Objects.requireNonNull(flags, "flags");
            flags = List.copyOf(flags);
        }
    }

    /** The quality report: totals, every flag-code count, sample limit and bounded sample in export order. */
    public record Report(long runId, RunStatusService.Status status, int checked, int flagged,
            Map<QualityFlag, Integer> byCode, int sampleLimit, List<Sample> sample) {

        public Report {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(byCode, "byCode");
            byCode = Collections.unmodifiableMap(new LinkedHashMap<>(byCode));
            sample = List.copyOf(sample);
        }
    }

    private final RunCandidateReview review;

    public RunQualityService(RunCandidateReview review) {
        this.review = Objects.requireNonNull(review, "review");
    }

    public Report report(Path workspace, long runId, int limit) {
        Objects.requireNonNull(workspace, "workspace");
        if (limit < 0 || limit > MAX_LIMIT) {
            throw new InvalidRequest("quality limit must be between 0 and " + MAX_LIMIT);
        }
        RunCandidateReview.Review reviewed = review.review(workspace, runId);
        Map<QualityFlag, Integer> byCode = emptyCounts();
        int flagged = 0;
        List<Sample> sample = new ArrayList<>();
        for (RunCandidateReview.ReviewedCandidate entry : reviewed.candidates()) {
            List<QualityFlag> flags = entry.qualityFlags();
            if (flags.isEmpty()) {
                continue;
            }
            flagged++;
            for (QualityFlag flag : flags) {
                byCode.merge(flag, 1, Integer::sum);
            }
            if (sample.size() < limit) {
                sample.add(new Sample(entry.candidate().candidateId(), flags));
            }
        }
        return new Report(runId, reviewed.status(), reviewed.candidates().size(), flagged, byCode, limit, sample);
    }

    private static Map<QualityFlag, Integer> emptyCounts() {
        Map<QualityFlag, Integer> counts = new LinkedHashMap<>();
        for (QualityFlag flag : QualityFlag.values()) {
            counts.put(flag, 0);
        }
        return counts;
    }
}
