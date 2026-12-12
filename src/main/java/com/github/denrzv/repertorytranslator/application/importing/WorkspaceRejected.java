package com.github.denrzv.repertorytranslator.application.importing;

/** The workspace is missing, locked, unsafe or incompatible. Exit code 3. */
public final class WorkspaceRejected extends RequestFailure {

    private static final long serialVersionUID = 1L;

    public WorkspaceRejected(String message) {
        super(message);
    }

    public WorkspaceRejected(String message, Throwable cause) {
        super(message, cause);
    }
}
