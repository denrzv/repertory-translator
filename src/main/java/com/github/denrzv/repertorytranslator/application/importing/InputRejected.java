package com.github.denrzv.repertorytranslator.application.importing;

/** The input failed a hard check, so nothing was published. Exit code 3. */
public final class InputRejected extends RequestFailure {

    private static final long serialVersionUID = 1L;

    public InputRejected(String message) {
        super(message);
    }

    public InputRejected(String message, Throwable cause) {
        super(message, cause);
    }
}
