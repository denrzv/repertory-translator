package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.domain.source.ChapterRecord;
import com.github.denrzv.repertorytranslator.domain.source.ReferenceRecord;
import com.github.denrzv.repertorytranslator.domain.source.RemedyLinkRecord;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;
import com.github.denrzv.repertorytranslator.domain.source.graph.Anomaly;
import com.github.denrzv.repertorytranslator.domain.source.graph.LinkResolution;
import com.github.denrzv.repertorytranslator.domain.source.graph.RubricPath;

/** Writes the rows of one staging snapshot in bounded batches, each committed in its own short transaction. */
public interface StagingWriter {

    void chapter(ChapterRecord chapter);

    void rubric(SourceRubric rubric);

    void remedyLink(RemedyLinkRecord link, LinkResolution resolution);

    void reference(ReferenceRecord reference);

    void path(RubricPath path);

    void anomaly(int sequence, Anomaly anomaly);

    /** Writes and commits everything buffered. */
    void flush();
}
