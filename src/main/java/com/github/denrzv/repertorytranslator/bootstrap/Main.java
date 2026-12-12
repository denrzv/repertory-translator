package com.github.denrzv.repertorytranslator.bootstrap;

import com.github.denrzv.repertorytranslator.adapter.in.cli.RepertoryCommand;
import com.github.denrzv.repertorytranslator.bootstrap.logging.RedactingWriter;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.time.Clock;
import picocli.CommandLine;
import picocli.CommandLine.Help.Ansi;

/**
 * Process entry point and composition root. This is the only class allowed to touch the process's standard
 * streams: stdout carries command results; stderr is wrapped in a {@link RedactingWriter} so that every
 * diagnostic passes through credential masking.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        PrintWriter out = new PrintWriter(new OutputStreamWriter(System.out, System.out.charset()), true);
        RedactingWriter err = new RedactingWriter(new OutputStreamWriter(System.err, System.err.charset()));
        int exitCode;
        try {
            exitCode = execute(args, out, err);
        } catch (Throwable failure) { // last resort: never let the JVM print a raw stack trace
            exitCode = InternalErrorReporter.report(failure, err);
        }
        out.flush();
        err.close();
        System.exit(exitCode);
    }

    /** Runs the CLI with the given arguments and writers and returns the process exit code. */
    public static int execute(String[] args, PrintWriter out, PrintWriter err) {
        return execute(new RepertoryCommand(), args, out, err);
    }

    /** Runs {@code command} as the root command; package-private so tests can inject commands. */
    static int execute(Object command, String[] args, PrintWriter out, PrintWriter err) {
        RedactingWriter protectedErr = err instanceof RedactingWriter redacting ? redacting : new RedactingWriter(err);
        try {
            FailureReporter failures = new FailureReporter();
            CommandLine commandLine = new CommandLine(command, new CommandFactory(Clock.systemUTC()))
                    .setOut(out)
                    .setErr(protectedErr)
                    .setColorScheme(CommandLine.Help.defaultColorScheme(Ansi.OFF))
                    .setParameterExceptionHandler(new ParameterErrorReporter())
                    .setExecutionExceptionHandler(failures)
                    .setExitCodeExceptionMapper(failures);
            return commandLine.execute(args);
        } finally {
            out.flush();
            protectedErr.drain();
        }
    }
}
