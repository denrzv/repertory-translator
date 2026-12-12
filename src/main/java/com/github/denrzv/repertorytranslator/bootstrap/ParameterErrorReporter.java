package com.github.denrzv.repertorytranslator.bootstrap;

import com.github.denrzv.repertorytranslator.adapter.in.cli.ExitCodes;
import com.github.denrzv.repertorytranslator.bootstrap.logging.Redactor;
import java.io.PrintWriter;
import picocli.CommandLine;
import picocli.CommandLine.IParameterExceptionHandler;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.UnmatchedArgumentException;

/**
 * Reports invalid command lines on the protected stderr channel. Messages are composed here rather than reusing
 * Picocli's text, because Picocli echoes rejected arguments verbatim: option values are never echoed, and
 * positional arguments are echoed only after redaction.
 */
final class ParameterErrorReporter implements IParameterExceptionHandler {

    @Override
    public int handleParseException(ParameterException exception, String[] args) {
        CommandLine commandLine = exception.getCommandLine();
        PrintWriter err = commandLine.getErr();
        if (exception instanceof UnmatchedArgumentException unmatched && !unmatched.getUnmatched().isEmpty()) {
            for (String argument : unmatched.getUnmatched()) {
                err.println(describeUnmatched(argument));
            }
        } else {
            err.println(Redactor.redact(exception.getMessage()));
        }
        commandLine.usage(err);
        err.flush();
        return ExitCodes.USAGE;
    }

    /** Describes one rejected argument without exposing option values. */
    static String describeUnmatched(String argument) {
        if (argument.startsWith("-") && argument.length() > 1) {
            int equals = argument.indexOf('=');
            String option = equals < 0 ? argument : argument.substring(0, equals) + "=" + Redactor.MARKER;
            return "Unknown option: '" + option + "'";
        }
        return "Unmatched argument: '" + Redactor.redact(argument) + "'";
    }
}
