package com.github.denrzv.repertorytranslator.application.importing;

import com.github.denrzv.repertorytranslator.domain.source.ChapterRecord;
import com.github.denrzv.repertorytranslator.domain.source.ReferenceRecord;
import com.github.denrzv.repertorytranslator.domain.source.RemedyLinkRecord;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;

/**
 * Receives source records from a reader, in this order: all chapters, all rubrics, all remedy links, then all
 * reference records. Each group is in ascending source position.
 */
public interface SourceSink {

    void chapter(ChapterRecord chapter);

    void rubric(SourceRubric rubric);

    void remedyLink(RemedyLinkRecord link);

    void reference(ReferenceRecord reference);
}
