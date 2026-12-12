package com.github.denrzv.repertorytranslator.domain.coverage;

/**
 * Coverage of one scope. Label and path counts are separate; quarantine does not change them.
 * {@code remedyLinked} is null when the snapshot has no remedy links (not applicable).
 */
public record ScopeCoverage(Scope scope, Labels labels, Paths paths, long quarantinedRows, RemedyLinked remedyLinked) {

    /** Label coverage. */
    public record Labels(long rows, long supplied, long gaps, long gapCodePoints) {
    }

    /** Full-path coverage. */
    public record Paths(long complete, long unresolved) {
    }

    /** Rows with at least one resolved, eligible remedy link, and how many of them have a complete path. */
    public record RemedyLinked(long rows, long completePaths) {
    }
}
