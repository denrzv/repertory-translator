package com.github.denrzv.repertorytranslator.adapter.in.cli;

/**
 * Process exit codes of the {@code repertory} CLI. This is a stable, documented contract (see README).
 * New codes are added here and documented before use.
 */
public final class ExitCodes {

    /** The requested operation completed successfully. */
    public static final int OK = 0;

    /** An unexpected internal failure occurred. */
    public static final int INTERNAL_ERROR = 1;

    /** The command line was invalid: unknown or missing arguments. */
    public static final int USAGE = 2;

    /** The input or the workspace was rejected: invalid source data, an unsafe or locked workspace. */
    public static final int DATA_REJECTED = 3;

    private ExitCodes() {
    }
}
