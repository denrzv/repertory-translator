package com.github.denrzv.repertorytranslator.domain.source.graph;

/**
 * A hard validation error: the whole import is rejected and nothing is published. The message identifies
 * records by row key, line or native ID only, never by label text.
 */
public final class SourceRejectedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SourceRejectedException(String message) {
        super(message);
    }
}
