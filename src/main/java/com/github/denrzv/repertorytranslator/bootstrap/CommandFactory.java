package com.github.denrzv.repertorytranslator.bootstrap;

import com.github.denrzv.repertorytranslator.adapter.in.cli.CoverageCommand;
import com.github.denrzv.repertorytranslator.adapter.in.cli.ImportCommand;
import com.github.denrzv.repertorytranslator.adapter.in.source.jsonl.JsonlSourceReader;
import com.github.denrzv.repertorytranslator.adapter.in.source.synthesis.SynthesisSourceReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.sqlite.SqliteWorkspaceStorage;
import com.github.denrzv.repertorytranslator.application.coverage.CoverageService;
import com.github.denrzv.repertorytranslator.application.importing.ImportSnapshotService;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.importing.SourceReaders;
import java.time.Clock;
import java.util.List;
import picocli.CommandLine;
import picocli.CommandLine.IFactory;

/**
 * Creates commands with their dependencies through explicit constructor injection. Services are built only when a
 * command runs, so help, version and invalid arguments never load the SQLite driver or touch the file system.
 */
final class CommandFactory implements IFactory {

    private final Clock clock;
    private final IFactory fallback = CommandLine.defaultFactory();

    CommandFactory(Clock clock) {
        this.clock = clock;
    }

    @Override
    public <K> K create(Class<K> type) throws Exception {
        if (type == ImportCommand.class) {
            return type.cast(new ImportCommand(this::importService));
        }
        if (type == CoverageCommand.class) {
            return type.cast(new CoverageCommand(() -> new CoverageService(new SqliteWorkspaceStorage(clock))));
        }
        return fallback.create(type);
    }

    private ImportSnapshotService importService() {
        return new ImportSnapshotService(
                new SourceReaders(List.of(new SynthesisSourceReader(), new JsonlSourceReader())),
                new LocalWorkspaceGuard(), new SqliteWorkspaceStorage(clock), InputFingerprinter.standard());
    }
}
