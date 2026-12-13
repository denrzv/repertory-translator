package com.github.denrzv.repertorytranslator.adapter.in.cli;

import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import com.github.denrzv.repertorytranslator.application.glossary.CandidateReport;
import com.github.denrzv.repertorytranslator.application.glossary.CandidateRequest;
import com.github.denrzv.repertorytranslator.application.glossary.GlossaryService;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** {@code repertory glossary}: candidate terms and approved, versioned glossary entries (design D6, D8). */
@Command(
        name = "glossary",
        mixinStandardHelpOptions = true,
        description = "Report glossary candidates and keep approved, versioned terminology decisions.",
        subcommands = {GlossaryCommand.Candidates.class, GlossaryCommand.Approve.class, GlossaryCommand.Retire.class,
            GlossaryCommand.ListEntries.class},
        footer = {"", CliOptions.EXIT_CODES})
public final class GlossaryCommand extends GroupCommand {

    private static final String NL = System.lineSeparator();
    private static final String VERSION = "version";

    /** {@code --preview} with its {@code --all-scopes} and {@code --jsonl} options (design D10). */
    static final class PreviewOptions {

        @Option(names = "--preview", description = "Report what the change would affect without writing anything.")
        boolean preview;

        @Option(names = "--all-scopes", description = CliOptions.ALL_SCOPES_DESCRIPTION + " With --preview only.")
        boolean allScopes;

        @Option(names = "--jsonl", description = "With --preview: print one JSON object per affected row.")
        boolean jsonl;

        /** Whether this is a preview; refuses preview options without {@code --preview} and both output formats. */
        boolean check(CommandSpec spec, boolean json) {
            if (!preview && (allScopes || jsonl)) {
                throw new ParameterException(spec.commandLine(), "--all-scopes and --jsonl require --preview");
            }
            if (json && jsonl) {
                throw new ParameterException(spec.commandLine(), "--json and --jsonl are mutually exclusive");
            }
            return preview;
        }
    }

    @Command(name = "candidates", mixinStandardHelpOptions = true,
            description = "Report recurring source terms with observed translations. Read only; nothing is stored.",
            footer = {"", CliOptions.EXAMPLES, "  repertory glossary candidates --dataset synthesis --jsonl", "",
                CliOptions.EXIT_CODES})
    public static final class Candidates extends MemoryCommand.WorkspaceCommand {

        @Option(names = "--dataset", required = true, paramLabel = "<id>",
                description = CliOptions.DATASET_DESCRIPTION)
        String dataset;

        @Option(names = "--snapshot", paramLabel = "<reference>", description = CliOptions.SNAPSHOT_DESCRIPTION)
        String snapshot;

        @Option(names = "--all-scopes", description = CliOptions.ALL_SCOPES_DESCRIPTION)
        boolean allScopes;

        @Option(names = "--min-frequency", paramLabel = "<n>", defaultValue = "3",
                description = "Minimum number of rows containing a term (default: 3).")
        int minFrequency;

        @Option(names = "--max-words", paramLabel = "<n>", defaultValue = "3",
                description = "Maximum words per term, 1 to 3 (default: 3).")
        int maxWords;

        @Option(names = "--limit", paramLabel = "<n>", defaultValue = "200",
                description = "Maximum number of candidates (default: 200).")
        int limit;

        @ArgGroup(exclusive = true, multiplicity = "0..1")
        OutputFormat format;

        public Candidates(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            CandidateReport report = services.candidates().candidates(new CandidateRequest(dataset, snapshot,
                    allScopes, minFrequency, maxWords, limit, workspace));
            if (format != null && format.jsonl) {
                StringBuilder lines = new StringBuilder();
                report.candidates().forEach(c -> lines.append(Json.MAPPER.writeValueAsString(candidate(c)))
                        .append(NL));
                return lines.toString();
            }
            return format != null && format.json ? json(report) : text(report);
        }

        private static String json(CandidateReport report) {
            ObjectNode node = header(report);
            ArrayNode candidates = node.putArray("candidates");
            report.candidates().forEach(c -> candidates.add(candidate(c)));
            return Json.write(node);
        }

        private static ObjectNode header(CandidateReport report) {
            ObjectNode node = Json.object();
            node.set("snapshot", Json.snapshot(report.snapshot()));
            node.put("rule", report.rule());
            node.put("revision", report.revision());
            node.put("glossaryVersion", report.glossaryVersion());
            node.put("stopWords", report.stopWords());
            node.put("scope", report.scope());
            return node;
        }

        private static ObjectNode candidate(CandidateReport.Candidate c) {
            ObjectNode node = Json.object();
            node.put("term", c.term());
            node.put("words", c.words());
            node.put("frequency", c.frequency());
            node.put("gapFrequency", c.gapFrequency());
            ArrayNode forms = node.putArray("forms");
            for (CandidateReport.Form form : c.forms()) {
                ObjectNode f = forms.addObject();
                f.put("text", form.text());
                f.put("support", form.support());
                f.set("supportByClass", MemoryRenderer.integers(form.supportByClass()));
            }
            node.put("containingEvidence", c.containingEvidence());
            node.put("approved", c.approved());
            return node;
        }

        private static String text(CandidateReport report) {
            return "Snapshot: " + report.snapshot().ref() + NL + "Rule: " + report.rule() + ", memory revision "
                    + report.revision() + ", glossary version " + report.glossaryVersion() + ", stop words "
                    + report.stopWords() + ", scope " + report.scope() + NL + "Candidates: "
                    + report.candidates().size() + " (use --json or --jsonl for the terms)" + NL;
        }
    }

    @Command(name = "approve", mixinStandardHelpOptions = true,
            description = "Record an approved terminology decision as a new glossary version.",
            footer = {"", CliOptions.EXAMPLES, "  repertory glossary approve --source-language en"
                + " --target-language ru --source-term \"stitching pain\" --target-term \"колющая боль\"", "",
                CliOptions.EXIT_CODES})
    public static final class Approve extends MemoryCommand.JsonCommand {

        @Option(names = "--source-language", required = true, paramLabel = "<code>", description = "Source language.")
        String sourceLanguage;

        @Option(names = "--target-language", required = true, paramLabel = "<code>", description = "Target language.")
        String targetLanguage;

        @Option(names = "--source-term", required = true, paramLabel = "<text>", description = "Source term.")
        String sourceTerm;

        @Option(names = "--target-term", required = true, paramLabel = "<text>", description = "Approved target term.")
        String targetTerm;

        @Option(names = "--dataset", paramLabel = "<id>", description = "Restrict the entry to one dataset.")
        String dataset;

        @Option(names = "--chapter-context", paramLabel = "<root source text>",
                description = "Restrict the entry to one chapter context.")
        String chapterContext;

        @Option(names = "--note", paramLabel = "<text>", description = "Note kept with the entry.")
        String note;

        @Mixin
        PreviewOptions preview = new PreviewOptions();

        public Approve(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            GlossaryService.ApproveRequest request = new GlossaryService.ApproveRequest(sourceLanguage,
                    targetLanguage, sourceTerm, targetTerm, dataset, chapterContext, note, workspace);
            if (preview.check(spec, json)) {
                return GlossaryPreviewRenderer.render(services.glossaryPreview().approve(request, preview.allScopes),
                        json, preview.jsonl);
            }
            GlossaryEntry entry = services.glossary().approve(request);
            return json ? Json.write(entry(entry)) : "Approved glossary entry " + entry.entryId() + " in version "
                    + entry.approvedInVersion() + NL;
        }
    }

    @Command(name = "retire", mixinStandardHelpOptions = true,
            description = "Retire a glossary entry from a new glossary version on.", footer = {"", CliOptions.EXIT_CODES})
    public static final class Retire extends MemoryCommand.JsonCommand {

        @Option(names = "--entry", required = true, paramLabel = "<id>", description = "Glossary entry ID.")
        String entry;

        @Option(names = "--reason", required = true, paramLabel = "<text>",
                description = CliOptions.REASON_DESCRIPTION)
        String reason;

        @Mixin
        PreviewOptions preview = new PreviewOptions();

        public Retire(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            if (preview.check(spec, json)) {
                return GlossaryPreviewRenderer.render(services.glossaryPreview().retire(entry, reason,
                        preview.allScopes, workspace), json, preview.jsonl);
            }
            int version = services.glossary().retire(entry, reason, workspace);
            if (json) {
                ObjectNode node = Json.object();
                node.put("entryId", entry);
                node.put(VERSION, version);
                return Json.write(node);
            }
            return "Retired glossary entry " + entry + " in version " + version + NL;
        }
    }

    @Command(name = "list", mixinStandardHelpOptions = true,
            description = "List the entries active at a glossary version. Read only.",
            footer = {"", CliOptions.EXIT_CODES})
    public static final class ListEntries extends MemoryCommand.JsonCommand {

        @Option(names = "--version", paramLabel = "<n>", description = "Glossary version (default: the current).")
        Integer version;

        public ListEntries(CliServices services) {
            super(services);
        }

        @Override
        String run() {
            GlossaryService.Listing listing = services.glossary().list(version, workspace);
            if (json) {
                ObjectNode node = Json.object();
                node.put(VERSION, listing.version());
                ArrayNode entries = node.putArray("entries");
                listing.active().forEach(e -> entries.add(entry(e)));
                return Json.write(node);
            }
            StringBuilder text = new StringBuilder("Glossary version ").append(listing.version()).append(": ")
                    .append(listing.active().size()).append(" active entries").append(NL);
            listing.active().forEach(e -> text.append(e.entryId()).append(' ').append(e.sourceLanguage())
                    .append('>').append(e.targetLanguage()).append(" \"").append(e.sourceTerm()).append("\" -> \"")
                    .append(e.targetTerm()).append('"').append(NL));
            return text.toString();
        }
    }

    static ObjectNode entry(GlossaryEntry e) {
        ObjectNode node = Json.object();
        node.put("entryId", e.entryId());
        node.put("status", "APPROVED");
        node.put("sourceLanguage", e.sourceLanguage());
        node.put("targetLanguage", e.targetLanguage());
        node.put("sourceTerm", e.sourceTerm());
        node.put("targetTerm", e.targetTerm());
        node.put("dataset", e.dataset());
        node.put("chapterContext", e.chapterContext());
        node.put("note", e.note());
        node.put("approvedInVersion", e.approvedInVersion());
        return node;
    }
}
