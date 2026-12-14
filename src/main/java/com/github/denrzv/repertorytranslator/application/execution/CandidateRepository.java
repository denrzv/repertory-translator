package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.domain.execution.ActiveSelection;
import com.github.denrzv.repertorytranslator.domain.execution.TranslationCandidate;

/**
 * Candidate and selection writes on the locked connection (execute-translation-runs, design D8). Candidates and
 * selection-history entries are append-only and never edited or deleted.
 */
public interface CandidateRepository {

    /**
     * Inserts an immutable candidate and returns its ID. Repeating an identical candidate for the same attempt,
     * effective input and row is idempotent; a conflicting candidate for the same identity is refused.
     */
    long add(TranslationCandidate candidate);

    /** The next sequence of one row's active-translation selection history. */
    long nextSelectionSequence(long snapshotId, com.github.denrzv.repertorytranslator.domain.source.RowKey rowKey,
            String targetLanguage);

    /**
     * Appends one entry to the active-translation selection history. Repeating the same run/candidate selection
     * is a no-op; selecting a different candidate for the same run and row is refused.
     */
    void select(ActiveSelection selection);
}
