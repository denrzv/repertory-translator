package com.github.denrzv.repertorytranslator.domain.planning;

/** A selector that is unknown, ambiguous, outside the working scope or without a word (exit code 2). */
public final class SelectionRejected extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SelectionRejected(String message) {
        super(message);
    }
}
