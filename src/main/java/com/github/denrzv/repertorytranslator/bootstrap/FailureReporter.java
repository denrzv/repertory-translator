package com.github.denrzv.repertorytranslator.bootstrap;

import com.github.denrzv.repertorytranslator.adapter.in.cli.ExitCodes;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.RequestFailure;
import com.github.denrzv.repertorytranslator.application.importing.WorkspaceRejected;
import java.io.PrintWriter;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;
import picocli.CommandLine.IExecutionExceptionHandler;
import picocli.CommandLine.IExitCodeExceptionMapper;
import picocli.CommandLine.ParseResult;

/**
 * Maps typed application failures to exit codes (design D10): {@link InvalidRequest} gives 2, {@link InputRejected}
 * and {@link WorkspaceRejected} give 3. Their messages are safe by construction and are written as one line through
 * the redacting stderr channel. Any other failure is reported by {@link InternalErrorReporter} with exit code 1.
 */
final class FailureReporter implements IExecutionExceptionHandler, IExitCodeExceptionMapper {

    @Override
    public int handleExecutionException(Exception exception, CommandLine commandLine, ParseResult parseResult) {
        PrintWriter err = commandLine.getErr();
        if (exception instanceof RequestFailure failure) {
            LoggerFactory.getLogger(FailureReporter.class).debug("Request failed", failure);
            err.println("repertory: " + failure.getMessage());
            err.flush();
            return getExitCode(failure);
        }
        return InternalErrorReporter.report(exception, err);
    }

    @Override
    public int getExitCode(Throwable failure) {
        return switch (failure) {
            case InvalidRequest ignored -> ExitCodes.USAGE;
            case InputRejected ignored -> ExitCodes.DATA_REJECTED;
            case WorkspaceRejected ignored -> ExitCodes.DATA_REJECTED;
            default -> ExitCodes.INTERNAL_ERROR;
        };
    }
}
