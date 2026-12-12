package com.github.denrzv.repertorytranslator.domain.memory;

import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.List;
import java.util.Objects;

/**
 * One immutable evidence entry (design D3, D4): a supplied target text for one source row, with its provenance,
 * source context, verbatim upstream tag, reuse scope and the rights recorded with its snapshot. Status and
 * flags are kept apart, as assessments and decisions.
 */
public record Evidence(String evidenceId, Origin origin, Location location, Content content, String upstreamTag,
        ReuseScope reuseScope, Rights rights) {

    /** Where the source row lives. */
    public record Location(DatasetId dataset, String snapshotRef, String rowKey, TypedValue nativeId,
            String sourceScope) {

        public Location {
            Objects.requireNonNull(dataset, "dataset");
            Objects.requireNonNull(snapshotRef, "snapshotRef");
            Objects.requireNonNull(rowKey, "rowKey");
            Objects.requireNonNull(nativeId, "nativeId");
            Objects.requireNonNull(sourceScope, "sourceScope");
        }
    }

    /** The texts: language pair, path kind, source text, verbatim ancestor texts and the target text. */
    public record Content(String sourceLanguage, String targetLanguage, PathKind pathKind, String sourceText,
            List<String> context, String targetText) {

        public Content {
            Objects.requireNonNull(sourceLanguage, "sourceLanguage");
            Objects.requireNonNull(targetLanguage, "targetLanguage");
            Objects.requireNonNull(pathKind, "pathKind");
            Objects.requireNonNull(sourceText, "sourceText");
            Objects.requireNonNull(targetText, "targetText");
            context = List.copyOf(context);
        }
    }

    public Evidence {
        Objects.requireNonNull(evidenceId, "evidenceId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(reuseScope, "reuseScope");
        Objects.requireNonNull(rights, "rights");
    }

    /** Creates evidence from a supplied label, deriving its ID and its scope from the snapshot rights. */
    public static Evidence supplied(Location location, Content content, String upstreamTag, Rights rights) {
        String id = EvidenceId.of(Origin.SUPPLIED_LABEL, location.snapshotRef(), location.rowKey(),
                content.targetText());
        return new Evidence(id, Origin.SUPPLIED_LABEL, location, content, upstreamTag,
                ReuseScope.fromRights(location.dataset(), rights.crossDatasetReuse()), rights);
    }

    /** Returns true when the stored ID equals the canonical ID of the identity fields. */
    public boolean hasCanonicalId() {
        return evidenceId.equals(EvidenceId.of(origin, location.snapshotRef(), location.rowKey(),
                content.targetText()));
    }

    /** The context keys derived from the source texts. */
    public ContextKeys keys() {
        return ContextKeys.of(content.sourceLanguage(), content.pathKind(), content.context(), content.sourceText());
    }

    public UpstreamClass upstreamClass() {
        return UpstreamClass.classify(upstreamTag);
    }

    /** The resolver's view of this entry with the given effective status. */
    public MatchEvidence toMatch(EvidenceStatus status, ContextKeys keys) {
        return new MatchEvidence(evidenceId, location.dataset(),
                new MatchEvidence.Source(location.snapshotRef(), location.rowKey(), content.sourceLanguage(),
                        content.targetLanguage()),
                content.targetText(), upstreamTag, reuseScope, status, keys);
    }
}
