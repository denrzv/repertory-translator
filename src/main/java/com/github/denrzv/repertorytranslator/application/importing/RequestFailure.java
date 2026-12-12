package com.github.denrzv.repertorytranslator.application.importing;

/**
 * A typed, expected failure of a use case. Its message is safe for stderr by construction: it identifies
 * records by line, row key or native ID and never contains label text or secrets.
 */
public abstract sealed class RequestFailure extends RuntimeException
        permits InvalidRequest, InputRejected, WorkspaceRejected {

    private static final long serialVersionUID = 1L;

    protected RequestFailure(String message) {
        super(message);
    }

    protected RequestFailure(String message, Throwable cause) {
        super(message, cause);
    }
}
