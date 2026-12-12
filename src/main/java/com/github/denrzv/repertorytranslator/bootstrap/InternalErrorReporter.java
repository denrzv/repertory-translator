package com.github.denrzv.repertorytranslator.bootstrap;

import com.github.denrzv.repertorytranslator.adapter.in.cli.ExitCodes;
import java.io.PrintWriter;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;
import picocli.CommandLine.IExecutionExceptionHandler;
import picocli.CommandLine.ParseResult;

/**
 * Reports unexpected failures without exposing exception messages, causes or stack traces on stderr. The full
 * exception is logged at DEBUG level, where the redacting log converters apply.
 */
final class InternalErrorReporter implements IExecutionExceptionHandler {

    static final String DEBUG_HINT = "rerun with -Drepertory.log.level=DEBUG for details";

    @Override
    public int handleExecutionException(Exception exception, CommandLine commandLine, ParseResult parseResult) {
        return report(exception, commandLine.getErr());
    }

    /** Writes one generic line naming only the failure type and returns {@link ExitCodes#INTERNAL_ERROR}. */
    static int report(Throwable failure, PrintWriter err) {
        logDetails(failure);
        err.println("repertory: internal error (" + typeName(failure) + "); " + DEBUG_HINT);
        err.flush();
        return ExitCodes.INTERNAL_ERROR;
    }

    private static void logDetails(Throwable failure) {
        try {
            LoggerFactory.getLogger(InternalErrorReporter.class).debug("Internal error", failure);
        } catch (RuntimeException | LinkageError loggingFailure) {
            // Logging itself is broken; the generic stderr line is still written.
        }
    }

    private static String typeName(Throwable failure) {
        String simpleName = failure.getClass().getSimpleName();
        return simpleName.isEmpty() ? failure.getClass().getName() : simpleName;
    }
}
