package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateOrigin;
import com.github.denrzv.repertorytranslator.domain.execution.CandidateQuality;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.quality.QualityFlag;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Minimal JSONL export of successful candidates: deterministic rows, atomic no-overwrite output outside the
 * workspace, and a summary of partial coverage and redistribution restrictions.
 */
public final class RunExportService {

    public static final String NOTICE = "This export is a local transfer file; results whose source snapshot"
            + " redistribution right is not PERMITTED must not be redistributed.";

    /** One successful candidate as exported; {@code nativeId} is null when its source row is missing. */
    public record Candidate(long candidateId, long runId, long planId, String planDigest, String snapshotRef,
            RightsDecision redistribution, String rowKey, NativeId nativeId, String targetLanguage, String targetText,
            CandidateOrigin origin, CandidateQuality quality, ProviderName provider, String modelType,
            String contractVersion, String settingsFingerprint, String requestId, Integer attemptSequence,
            String effectiveInputId, String unitId, List<String> evidenceIds, int workItemPosition,
            String createdAt) {

        public Candidate {
            Objects.requireNonNull(planDigest, "planDigest");
            Objects.requireNonNull(snapshotRef, "snapshotRef");
            Objects.requireNonNull(redistribution, "redistribution");
            Objects.requireNonNull(rowKey, "rowKey");
            Objects.requireNonNull(targetLanguage, "targetLanguage");
            Objects.requireNonNull(targetText, "targetText");
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(quality, "quality");
            Objects.requireNonNull(effectiveInputId, "effectiveInputId");
            Objects.requireNonNull(unitId, "unitId");
            evidenceIds = List.copyOf(evidenceIds);
            Objects.requireNonNull(createdAt, "createdAt");
        }
    }

    /** One exported candidate row with its offline quality flags, assembled segment path and no source text. */
    public record Row(Candidate candidate, List<QualityFlag> qualityFlags, String targetPath) {

        public Row {
            Objects.requireNonNull(candidate, "candidate");
            Objects.requireNonNull(qualityFlags, "qualityFlags");
            qualityFlags = List.copyOf(qualityFlags);
        }
    }

    /** The export summary: counts, digest, partial coverage and run status. */
    public record ExportResult(long runId, Path output, int exported, int notRedistributable, String sha256,
            boolean partial, RunStatusService.Status status) {
    }

    private final RunCandidateReview review;
    private final RunExportWriter writer;
    private final Runnable beforePublish;

    public RunExportService(RunCandidateReview review, RunExportWriter writer) {
        this(review, writer, () -> { });
    }

    /** With a hook before publication, for tests of a destination created meanwhile. */
    public RunExportService(RunCandidateReview review, RunExportWriter writer, Runnable beforePublish) {
        this.review = Objects.requireNonNull(review, "review");
        this.writer = Objects.requireNonNull(writer, "writer");
        this.beforePublish = Objects.requireNonNull(beforePublish, "beforePublish");
    }

    public ExportResult export(Path workspace, long runId, Path output) {
        Objects.requireNonNull(workspace, "workspace");
        Path target = checkOutput(output, workspace);
        RunCandidateReview.Review reviewed = review.review(workspace, runId);
        List<Row> rows = reviewed.candidates().stream()
                .map(entry -> new Row(entry.candidate(), entry.qualityFlags(), entry.targetPath()))
                .toList();
        int notRedistributable = (int) rows.stream()
                .filter(row -> row.candidate().redistribution() != RightsDecision.PERMITTED).count();
        String sha256 = writer.write(target, rows, beforePublish);
        return new ExportResult(runId, target, rows.size(), notRedistributable, sha256,
                reviewed.status().partialCoverage(), reviewed.status());
    }

    private static Path checkOutput(Path output, Path workspace) {
        Objects.requireNonNull(output, "output");
        Path absolute = output.toAbsolutePath().normalize();
        if (Files.exists(absolute, LinkOption.NOFOLLOW_LINKS)) {
            throw new InvalidRequest("the output exists: " + output);
        }
        Path parent = absolute.getParent();
        Path realParent;
        try {
            realParent = parent.toRealPath();
        } catch (IOException e) {
            throw new InvalidRequest("the output directory does not exist: " + parent);
        }
        Path realWorkspace;
        try {
            realWorkspace = workspace.toRealPath();
        } catch (IOException e) {
            realWorkspace = workspace.toAbsolutePath().normalize();
        }
        if (realParent.startsWith(realWorkspace)) {
            throw new InvalidRequest("the output lies inside the workspace: " + output);
        }
        return realParent.resolve(absolute.getFileName());
    }
}
