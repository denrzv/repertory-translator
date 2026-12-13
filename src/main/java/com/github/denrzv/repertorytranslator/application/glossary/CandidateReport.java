package com.github.denrzv.repertorytranslator.application.glossary;

import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import java.util.List;
import java.util.Map;

/**
 * The candidate report: snapshot, rule version, memory revision, glossary version, stop-word list, scope and the
 * candidates in order.
 */
public record CandidateReport(SnapshotInfo snapshot, String rule, long revision, int glossaryVersion,
        String stopWords, String scope, List<Candidate> candidates) {

    /**
     * One candidate: term, word count, frequencies, the observed target forms of whole-label evidence, the number
     * of usable evidence entries whose source text contains the term, and whether an active approved entry exists.
     */
    public record Candidate(String term, int words, long frequency, long gapFrequency, List<Form> forms,
            long containingEvidence, boolean approved) {
    }

    /** An observed target form with support in total and per upstream class. */
    public record Form(String text, int support, Map<UpstreamClass, Integer> supportByClass) {
    }
}
