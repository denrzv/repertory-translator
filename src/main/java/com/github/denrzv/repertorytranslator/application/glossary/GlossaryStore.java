package com.github.denrzv.repertorytranslator.application.glossary;

import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;

/** The glossary store under the workspace lock. Each write is one short transaction with a new version. */
public interface GlossaryStore extends GlossaryQueries {

    /** Removes abandoned staging snapshots and memory revisions, as every mutating command does. */
    int recoverAbandonedWork();

    /** Inserts version N+1 of kind {@code APPROVE} and the entry {@code g<N+1>}; returns the stored entry. */
    GlossaryEntry approve(NewEntry entry);

    /** Inserts version N+1 of kind {@code RETIRE} and the retirement of {@code entryId}; returns the version. */
    int retire(String entryId, String reason);

    /** A new entry with its keys. */
    record NewEntry(String sourceLanguage, String targetLanguage, String sourceTerm, String targetTerm,
            String dataset, String chapterContext, String note) {
    }
}
