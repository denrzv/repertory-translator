package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.planning.PlanQueryService;
import com.github.denrzv.repertorytranslator.application.planning.StoredPlan;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Renders a stored plan report as text and builds the live, never-stored sections of {@code plan show}. */
final class PlanRenderer {

    private static final String NL = System.lineSeparator();
    private static final String INDENT = "  ";
    private static final String COLON = ": ";
    private static final String ITEMS = "items";
    private static final String UNKNOWN = "UNKNOWN";
    private static final String AMOUNT = "amount";
    private static final String DISPATCHABLE = "dispatchable";

    private PlanRenderer() {
    }

    static String text(String reportJson) {
        JsonNode report = Json.MAPPER.readTree(reportJson);
        StringBuilder out = new StringBuilder();
        JsonNode snapshot = report.get("snapshot");
        line(out, "Plan digest", report.get("planDigest").stringValue());
        line(out, "Snapshot", snapshot.get("ref").stringValue());
        line(out, "Rights", "externalProcessing " + snapshot.get("rights").get("externalProcessing").stringValue());
        line(out, "Mode", report.get("mode").stringValue() + (report.get("memoryOnly").booleanValue()
                ? " (memory-only: no provider dispatch, remote verification or fallback)" : ""));
        selection(out, report.get("selection"));
        routes(out, report.get("routes"));
        paths(out, report.get("paths"));
        firstRound(out, report.get("firstRound"));
        estimate(out, report.get("estimate"));
        eligibility(out, report.get("eligibility"));
        out.append("Notices:");
        report.get("notices").forEach(n -> out.append(' ').append(n.stringValue()));
        return out.append(NL).toString();
    }

    private static void selection(StringBuilder out, JsonNode s) {
        line(out, "Selected", s.get("selected").asString() + " (scheduled " + s.get("scheduled").asString()
                + ", preserved " + s.get("preserved").asString() + ", excluded " + s.get("excluded").asString()
                + ")");
        counts(out, "Excluded by reason", s.get("excludedByReason"));
    }

    private static void routes(StringBuilder out, JsonNode r) {
        counts(out, "Routes", r.get("byRoute"));
        counts(out, "Memory decisions", r.get("byMemoryDecision"));
        line(out, "Units", r.get("units").asString() + ", effective inputs " + r.get("effectiveInputs").asString()
                + ", hints transmitted " + r.get("hintsTransmitted").asString() + ", hints excluded by rights "
                + r.get("hintsExcludedByRights").asString());
    }

    private static void paths(StringBuilder out, JsonNode p) {
        out.append("Complete paths (").append(p.get("notice").stringValue()).append("):").append(NL);
        p.get("stages").forEach(s -> stage(out, s));
        if (!p.get("hypothetical").isNull()) {
            stage(out, p.get("hypothetical"));
        }
    }

    private static void stage(StringBuilder out, JsonNode s) {
        out.append(INDENT).append(s.get("stage").stringValue()).append(COLON).append(s.get("complete").asString());
        if (!s.get("remedyLinkedComplete").isNull()) {
            out.append(" (remedy-linked ").append(s.get("remedyLinkedComplete").asString()).append(')');
        }
        out.append(" [").append(s.get("basis").stringValue()).append(']').append(NL);
    }

    private static void firstRound(StringBuilder out, JsonNode f) {
        line(out, "First round", f.get(ITEMS).asString() + " items, " + f.get("sourceCodePoints").asString()
                + " source code points, summed credit " + f.get("summedCredit").asString() + " ["
                + f.get("creditBasis").stringValue() + "]");
    }

    private static void estimate(StringBuilder out, JsonNode e) {
        out.append("Estimate (").append(e.get("basis").stringValue()).append(", ")
                .append(e.get("billingBound").stringValue()).append("):").append(NL);
        if (e.has("dispatchHypothesis")) {
            out.append(INDENT).append("These costs assume external processing would be permitted; the snapshot does"
                    + " not permit it and the plan is not dispatchable (").append(e.get("dispatchHypothesis")
                    .stringValue()).append("; ").append(e.get("permission").stringValue()).append(')').append(NL);
        }
        JsonNode provider = e.get("volumes").get("provider");
        out.append(INDENT).append("provider volumes: ").append(provider.get(ITEMS).asString()).append(" items, ")
                .append(provider.get("effectiveInputs").asString()).append(" effective inputs, code points");
        provider.get("codePoints").properties().forEach(c -> out.append(' ').append(c.getKey()).append('=')
                .append(c.getValue().isNull() ? UNKNOWN : c.getValue().asString()));
        JsonNode requests = e.get("requests").get("requests");
        out.append(", requests ").append(requests.isNull() ? UNKNOWN : requests.asString()).append(NL);
        e.get("totals").forEach(total -> total(out, total));
        if (!e.get("budget").isNull()) {
            out.append(INDENT).append("budget: ").append(e.get("budget").toString()).append(NL);
        }
    }

    private static void total(StringBuilder out, JsonNode total) {
        out.append(INDENT).append(total.get("scenario").stringValue()).append(COLON)
                .append(total.get("coverage").stringValue());
        for (JsonNode c : total.get("currencies")) {
            out.append(' ').append(c.get("currency").stringValue()).append(' ').append(c.get(AMOUNT).isNull()
                    ? UNKNOWN + " (known part " + c.get("knownPartialSum").stringValue() + ")"
                    : c.get(AMOUNT).stringValue());
        }
        if (total.get("unknown").booleanValue()) {
            // Shown even without any currency, as with no profile: a missing input never reads as a completed cost.
            out.append(' ').append(UNKNOWN).append(" (");
            JsonNode reasons = total.get("unknownReasons");
            for (int i = 0; i < reasons.size(); i++) {
                out.append(i == 0 ? "" : ", ").append(reasons.get(i).stringValue());
            }
            out.append(')');
        }
        if (total.has("label")) {
            out.append(" [").append(total.get("label").stringValue()).append(']');
        }
        out.append(NL);
    }

    private static void eligibility(StringBuilder out, JsonNode e) {
        line(out, "Dispatch", (e.get(DISPATCHABLE).booleanValue() ? "eligible" : "blocked: "
                + e.get("dispatchBlockReason").stringValue()) + " (" + e.get("notice").stringValue() + ")");
    }

    private static void counts(StringBuilder out, String label, JsonNode counts) {
        if (counts.isEmpty()) {
            return;
        }
        out.append(label).append(':');
        counts.properties().forEach(c -> out.append(' ').append(c.getKey()).append('=')
                .append(c.getValue().asString()));
        out.append(NL);
    }

    private static void line(StringBuilder out, String label, String value) {
        out.append(label).append(COLON).append(value).append(NL);
    }

    static ObjectNode currentVersions(PlanQueryService.CurrentVersions v) {
        ObjectNode node = Json.object();
        node.put("pinnedMemoryRevision", v.pinnedMemoryRevision());
        node.put("latestMemoryRevision", v.latestMemoryRevision());
        node.put("memoryNewer", v.memoryNewer());
        node.put("pinnedGlossaryVersion", v.pinnedGlossaryVersion());
        node.put("latestGlossaryVersion", v.latestGlossaryVersion());
        node.put("glossaryNewer", v.glossaryNewer());
        return node;
    }

    static String currentVersionsText(PlanQueryService.CurrentVersions v) {
        return "Current versions: memory revision " + v.latestMemoryRevision() + " (plan pins "
                + v.pinnedMemoryRevision() + (v.memoryNewer() ? ", newer exists" : "") + "), glossary version "
                + v.latestGlossaryVersion() + " (plan pins " + v.pinnedGlossaryVersion()
                + (v.glossaryNewer() ? ", newer exists" : "") + ")" + NL;
    }

    static ObjectNode summary(StoredPlan p) {
        ObjectNode node = Json.object();
        node.put("planId", p.planId());
        node.put("planDigest", p.planDigest());
        node.put("dataset", p.datasetId());
        node.put("snapshot", p.snapshotRef());
        node.put("mode", p.mode());
        node.put("memoryOnly", p.memoryOnly());
        node.put("sourceLanguage", p.sourceLanguage());
        node.put("targetLanguage", p.targetLanguage());
        node.put("memoryRevision", p.memoryRevision());
        node.put("glossaryVersion", p.glossaryVersion());
        node.put(ITEMS, p.itemCount());
        node.put("reportFormat", p.reportFormat());
        node.put("createdAt", p.createdAt());
        return node;
    }
}
