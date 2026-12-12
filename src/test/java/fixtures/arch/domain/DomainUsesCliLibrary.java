package fixtures.arch.domain;

import picocli.CommandLine;

/** Architecture fixture: a domain class that depends on the command-line parsing library. */
public final class DomainUsesCliLibrary {
    public CommandLine commandLine() {
        return new CommandLine(this);
    }
}
