package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.execution.ResumeService;
import com.github.denrzv.repertorytranslator.application.execution.RunExportService;
import com.github.denrzv.repertorytranslator.application.execution.RunQualityService;
import com.github.denrzv.repertorytranslator.application.execution.RunStatusService;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryCandidateService;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryService;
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
import com.github.denrzv.repertorytranslator.application.provider.ProviderCatalog;
import com.github.denrzv.repertorytranslator.application.provider.ProviderPreviewService;
import com.github.denrzv.repertorytranslator.application.provider.ProviderSettingsReader;

/**
 * Creates the memory and glossary services when a command runs, so help and usage errors never open a workspace.
 * Implemented by the composition root.
 */
public interface CliServices {

    BuildMemoryService build();

    LookupService lookup();

    MemoryStatusService status();

    EvidenceDecisionService decisions();

    EvidencePolicyService policies();

    ExportMemoryService export();

    ImportMemoryService importer();

    GlossaryCandidateService candidates();

    GlossaryService glossary();

    PlanService plans();

    PlanQueryService planQueries();

    GlossaryPreviewService glossaryPreview();

    ProviderSettingsReader providerSettings();

    ProviderCatalog providerCatalog();

    ProviderPreviewService providerPreview();

    ResumeService runService();

    RunStatusService runStatus();

    RunExportService runExport();

    RunQualityService runQuality();
}
