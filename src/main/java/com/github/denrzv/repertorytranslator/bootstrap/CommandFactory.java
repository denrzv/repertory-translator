package com.github.denrzv.repertorytranslator.bootstrap;

import com.github.denrzv.repertorytranslator.adapter.in.cli.CliServices;
import com.github.denrzv.repertorytranslator.adapter.in.cli.CoverageCommand;
import com.github.denrzv.repertorytranslator.adapter.in.cli.ImportCommand;
import com.github.denrzv.repertorytranslator.adapter.in.source.jsonl.JsonlSourceReader;
import com.github.denrzv.repertorytranslator.adapter.in.source.oorep.OorepSourceReader;
import com.github.denrzv.repertorytranslator.adapter.in.source.synthesis.SynthesisSourceReader;
import com.github.denrzv.repertorytranslator.adapter.out.bundle.JsonlMemoryBundles;
import com.github.denrzv.repertorytranslator.adapter.out.environment.EnvironmentCredentials;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProviderSettingsReader;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.LocalWorkspaceGuard;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonExecutionContextCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonlRunExportWriter;
import com.github.denrzv.repertorytranslator.adapter.out.sqlite.SqliteWorkspaceStorage;
import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.coverage.CoverageService;
import com.github.denrzv.repertorytranslator.application.execution.ResumeService;
import com.github.denrzv.repertorytranslator.application.execution.RunCandidateReview;
import com.github.denrzv.repertorytranslator.application.execution.RunExportService;
import com.github.denrzv.repertorytranslator.application.execution.RunOrchestrator;
import com.github.denrzv.repertorytranslator.application.execution.RunQualityService;
import com.github.denrzv.repertorytranslator.application.execution.RunStatusService;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryCandidateService;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryService;
import com.github.denrzv.repertorytranslator.application.importing.ImportSnapshotService;
import com.github.denrzv.repertorytranslator.application.importing.InputFingerprinter;
import com.github.denrzv.repertorytranslator.application.importing.SourceReaders;
import com.github.denrzv.repertorytranslator.application.interchange.ExportMemoryService;
import com.github.denrzv.repertorytranslator.application.interchange.ImportMemoryService;
import com.github.denrzv.repertorytranslator.application.memory.BuildMemoryService;
import com.github.denrzv.repertorytranslator.application.memory.EvidenceDecisionService;
import com.github.denrzv.repertorytranslator.application.memory.EvidencePolicyService;
import com.github.denrzv.repertorytranslator.application.memory.LookupService;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStatusService;
import com.github.denrzv.repertorytranslator.application.planning.GlossaryPreviewService;
import com.github.denrzv.repertorytranslator.application.planning.PlanQueryService;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.application.provider.PlanContextLoader;
import com.github.denrzv.repertorytranslator.application.provider.ProviderCatalog;
import com.github.denrzv.repertorytranslator.application.provider.ProviderPreviewService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderSettingsReader;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import java.time.Clock;
import java.util.List;
import picocli.CommandLine.IFactory;
import picocli.CommandLine;

/**
 * Creates commands with their dependencies through explicit constructor injection. Services are built only when a
 * command runs, so help, version and invalid arguments never load the SQLite driver or touch the file system.
 */
final class CommandFactory implements IFactory {

    private final Clock clock;
    private final IFactory fallback = CommandLine.defaultFactory();
    private final CliServices services = new Services();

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
        try {
            return type.getConstructor(CliServices.class).newInstance(services);
        } catch (NoSuchMethodException e) {
            return fallback.create(type);
        }
    }

    private ImportSnapshotService importService() {
        return new ImportSnapshotService(
                new SourceReaders(List.of(new SynthesisSourceReader(), new JsonlSourceReader(),
                        new OorepSourceReader())),
                new LocalWorkspaceGuard(), new SqliteWorkspaceStorage(clock), InputFingerprinter.standard());
    }

    /** Builds each memory or glossary service when its command runs. */
    private final class Services implements CliServices {

        private SqliteWorkspaceStorage storage() {
            return new SqliteWorkspaceStorage(clock);
        }

        private WorkspaceMutation mutation() {
            return new WorkspaceMutation(new LocalWorkspaceGuard());
        }

        @Override
        public BuildMemoryService build() {
            return new BuildMemoryService(mutation(), storage(), new EvidenceFlagger());
        }

        @Override
        public LookupService lookup() {
            return new LookupService(storage());
        }

        @Override
        public MemoryStatusService status() {
            return new MemoryStatusService(storage());
        }

        @Override
        public EvidenceDecisionService decisions() {
            return new EvidenceDecisionService(mutation(), storage());
        }

        @Override
        public EvidencePolicyService policies() {
            return new EvidencePolicyService(mutation(), storage());
        }

        @Override
        public ExportMemoryService export() {
            return new ExportMemoryService(storage(), new JsonlMemoryBundles());
        }

        @Override
        public ImportMemoryService importer() {
            return new ImportMemoryService(mutation(), new LocalWorkspaceGuard(), storage(),
                    new JsonlMemoryBundles(), InputFingerprinter.standard());
        }

        @Override
        public GlossaryCandidateService candidates() {
            SqliteWorkspaceStorage storage = storage();
            return new GlossaryCandidateService(storage, storage);
        }

        @Override
        public GlossaryService glossary() {
            return new GlossaryService(mutation(), storage());
        }

        @Override
        public PlanService plans() {
            return new PlanService(mutation(), storage(), new JsonProfileReader(), new JsonReportCodec());
        }

        @Override
        public PlanQueryService planQueries() {
            return new PlanQueryService(storage());
        }

        @Override
        public GlossaryPreviewService glossaryPreview() {
            return new GlossaryPreviewService(storage());
        }

        @Override
        public ProviderSettingsReader providerSettings() {
            return new JsonProviderSettingsReader();
        }

        @Override
        public ProviderCatalog providerCatalog() {
            return ProviderAdapters.catalog(clock);
        }

        @Override
        public ProviderPreviewService providerPreview() {
            return new ProviderPreviewService(storage(), new PlanContextLoader(new JsonProfileReader()),
                    new ProviderAdapters(clock));
        }

        @Override
        public ResumeService runService() {
            SqliteWorkspaceStorage storage = storage();
            RunOrchestrator orchestrator = new RunOrchestrator(storage, storage, storage, new ProviderAdapters(clock),
                    new JsonProfileReader(), new JsonProviderSettingsReader(), new JsonExecutionContextCodec(),
                    new EnvironmentCredentials(), clock, millis -> Thread.sleep(millis));
            return new ResumeService(mutation(), storage, orchestrator);
        }

        @Override
        public RunStatusService runStatus() {
            return new RunStatusService(storage());
        }

        @Override
        public RunExportService runExport() {
            return new RunExportService(new RunCandidateReview(storage(), new JsonExecutionContextCodec()),
                    new JsonlRunExportWriter());
        }

        @Override
        public RunQualityService runQuality() {
            return new RunQualityService(new RunCandidateReview(storage(), new JsonExecutionContextCodec()));
        }
    }
}
