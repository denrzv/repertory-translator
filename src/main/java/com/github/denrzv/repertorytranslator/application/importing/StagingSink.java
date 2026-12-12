package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.domain.source.ChapterRecord;
import com.github.denrzv.repertorytranslator.domain.source.ReferenceRecord;
import com.github.denrzv.repertorytranslator.domain.source.RemedyLinkRecord;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;
import com.github.denrzv.repertorytranslator.domain.source.graph.Anomaly;
import com.github.denrzv.repertorytranslator.domain.source.graph.Eligibility;
import com.github.denrzv.repertorytranslator.domain.source.graph.GraphNode;
import com.github.denrzv.repertorytranslator.domain.source.graph.LinkResolution;
import com.github.denrzv.repertorytranslator.domain.source.graph.LinkResolver;
import com.github.denrzv.repertorytranslator.domain.source.graph.NativeIdIndex;
import java.util.ArrayList;
import java.util.List;

/**
 * Streams reader records into the staging writer. Only light graph nodes are kept; once the first remedy link
 * arrives the native-ID index is complete, so links are resolved as they stream (design D3 step 5).
 */
final class StagingSink implements SourceSink {

    private enum Phase {
        CHAPTERS,
        RUBRICS,
        LINKS,
        REFERENCES
    }

    private final StagingWriter writer;
    private final NativeIdIndex index = new NativeIdIndex();
    private final List<Anomaly> linkAnomalies = new ArrayList<>();
    private LinkResolver resolver;
    private Phase phase = Phase.CHAPTERS;
    private long chapters;
    private long links;
    private long quarantinedLinks;
    private long references;

    StagingSink(StagingWriter writer) {
        this.writer = writer;
    }

    @Override
    public void chapter(ChapterRecord chapter) {
        advance(Phase.CHAPTERS);
        writer.chapter(chapter);
        chapters++;
    }

    @Override
    public void rubric(SourceRubric rubric) {
        advance(Phase.RUBRICS);
        index.add(GraphNode.of(rubric));
        writer.rubric(rubric);
    }

    @Override
    public void remedyLink(RemedyLinkRecord link) {
        advance(Phase.LINKS);
        if (resolver == null) {
            resolver = new LinkResolver(index);
        }
        LinkResolution resolution = resolver.resolve(link);
        writer.remedyLink(link, resolution);
        linkAnomalies.addAll(resolution.anomalies());
        links++;
        if (resolution.quarantine().eligibility() == Eligibility.QUARANTINED) {
            quarantinedLinks++;
        }
    }

    @Override
    public void reference(ReferenceRecord reference) {
        advance(Phase.REFERENCES);
        writer.reference(reference);
        references++;
    }

    private void advance(Phase next) {
        if (next.ordinal() < phase.ordinal()) {
            throw new IllegalStateException("reader yielded " + next + " after " + phase);
        }
        phase = next;
    }

    NativeIdIndex index() {
        return index;
    }

    List<Anomaly> linkAnomalies() {
        return linkAnomalies;
    }

    long chapters() {
        return chapters;
    }

    long links() {
        return links;
    }

    long quarantinedLinks() {
        return quarantinedLinks;
    }

    long references() {
        return references;
    }
}
