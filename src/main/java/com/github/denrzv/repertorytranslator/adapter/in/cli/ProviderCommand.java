package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.provider.ProviderPreview;
import com.github.denrzv.repertorytranslator.application.provider.ProviderPreviewService;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code repertory provider} (design D10): lists the provider adapters and previews how a stored plan would be
 * split into requests. No subcommand writes to the workspace, opens a network connection or reads a credential.
 */
@Command(
        name = "provider",
        mixinStandardHelpOptions = true,
        description = "List translation providers and preview requests for a stored plan. Nothing is sent and no"
                + " credential is read.",
        subcommands = {ProviderCommand.ListProviders.class, ProviderCommand.Preview.class},
        footer = {"", CliOptions.EXIT_CODES})
public final class ProviderCommand extends GroupCommand {

    static final String SETTINGS_DESCRIPTION = "Local provider settings file (repertory-provider-settings v1)."
            + " Never holds credentials.";

    @Command(name = "list", mixinStandardHelpOptions = true,
            description = "List providers with contract versions, verification dates, destinations, retention and"
                    + " capabilities; with --settings also each settings fingerprint.",
            footer = {"", CliOptions.EXAMPLES, "  repertory provider list --settings provider-settings.json --json",
                "", CliOptions.EXIT_CODES})
    public static final class ListProviders implements Callable<Integer> {

        private final CliServices services;

        @Spec
        CommandSpec spec;

        @Option(names = "--settings", paramLabel = "<file>", description = SETTINGS_DESCRIPTION)
        Path settings;

        @Option(names = "--json", description = CliOptions.JSON_DESCRIPTION)
        boolean json;

        public ListProviders(CliServices services) {
            this.services = services;
        }

        @Override
        public Integer call() {
            ProviderSettingsFile file = settings == null ? null : services.providerSettings().read(settings);
            var listed = services.providerCatalog().list(file);
            PrintWriter out = spec.commandLine().getOut();
            out.print(json ? ProviderRenderer.listJson(listed) : ProviderRenderer.listText(listed));
            out.flush();
            return ExitCodes.OK;
        }
    }

    @Command(name = "preview", mixinStandardHelpOptions = true,
            description = "Preview the requests of a stored plan for one provider without sending anything. Read"
                    + " only; reads no credential and makes no glossary call.",
            footer = {"", CliOptions.EXAMPLES, "  repertory provider preview --plan 1 --provider mock",
                "  repertory provider preview --plan 1 --provider deepl --settings provider-settings.json --json",
                "", CliOptions.EXIT_CODES})
    public static final class Preview extends MemoryCommand.WorkspaceCommand {

        @Option(names = "--plan", required = true, paramLabel = "<id>", description = "Plan ID.")
        long plan;

        @Option(names = "--provider", required = true, paramLabel = "mock|deepl|openai",
                description = "Provider to preview.")
        String provider;

        @Option(names = "--settings", paramLabel = "<file>",
                description = SETTINGS_DESCRIPTION + " Required for deepl and openai.")
        Path settings;

        @Option(names = "--show-payload", description = "Also print each request body. It contains source text.")
        boolean showPayload;

        @ArgGroup(exclusive = true, multiplicity = "0..1")
        OutputFormat format;

        public Preview(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            ProviderName name;
            try {
                name = ProviderName.parse(provider);
            } catch (IllegalArgumentException e) {
                throw new InvalidRequest(e.getMessage(), e);
            }
            ProviderSettingsFile file = settings == null ? null : services.providerSettings().read(settings);
            ProviderPreview preview = services.providerPreview().preview(new ProviderPreviewService.Request(plan,
                    name, file, showPayload, workspace));
            if (format != null && format.jsonl) {
                return ProviderRenderer.previewJsonl(preview);
            }
            if (format != null && format.json) {
                return ProviderRenderer.previewJson(preview);
            }
            return ProviderRenderer.previewText(preview);
        }
    }
}
