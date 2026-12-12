package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import java.util.List;

/**
 * The path digest of a resolved row: {@code canon-v1} over the TEXT {@code repertory-path-v1} and a LIST with one
 * {@code [native ID, source text]} element per row from the root to the row, both included.
 */
public final class PathDigest {

    static final String DOMAIN = "repertory-path-v1";

    /** One row of a path. */
    public record Step(NativeId nativeId, String sourceText) {
    }

    private PathDigest() {
    }

    /** Computes the digest of the path given root first. */
    public static String of(List<Step> rootFirst) {
        CanonicalEncoder encoder = CanonicalEncoder.sha256().text(DOMAIN).list(rootFirst.size());
        for (Step step : rootFirst) {
            encoder.list(2).value(step.nativeId().value()).text(step.sourceText());
        }
        return encoder.hexDigest();
    }
}
