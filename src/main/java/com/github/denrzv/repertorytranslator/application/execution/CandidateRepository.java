package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.domain.execution.ActiveSelection;
import com.github.denrzv.repertorytranslator.domain.execution.TranslationCandidate;

/**
 * Candidate and selection writes on the locked connection (execute-translation-runs, design D8). Candidates and
 * selection-history entries are append-only and never edited or deleted.
 */
public interface CandidateRepository {

    /** Inserts an immutable candidate and returns its ID. */
    long add(TranslationCandidate candidate);

    /** Appends one entry to the active-translation selection history. */
    void select(ActiveSelection selection);
}
