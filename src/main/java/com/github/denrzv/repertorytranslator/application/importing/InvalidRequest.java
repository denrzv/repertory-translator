package com.github.denrzv.repertorytranslator.application.importing;

/** The request is invalid: bad options, paths or a snapshot selection. Exit code 2. */
public final class InvalidRequest extends RequestFailure {

    private static final long serialVersionUID = 1L;

    public InvalidRequest(String message) {
        super(message);
    }

    public InvalidRequest(String message, Throwable cause) {
        super(message, cause);
    }
}
