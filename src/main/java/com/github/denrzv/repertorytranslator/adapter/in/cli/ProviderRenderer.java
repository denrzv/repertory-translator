package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.provider.ProviderCatalog;
import com.github.denrzv.repertorytranslator.application.provider.ProviderPreview;
import com.github.denrzv.repertorytranslator.application.provider.ReservationEstimate;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import java.util.List;
import java.util.stream.Collectors;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Renders {@code provider list} and {@code provider preview}; amounts are decimal strings. */
final class ProviderRenderer {

    private static final String NL = System.lineSeparator();
    private static final String REASON = "reason";
    private static final String DETAIL = "detail";
    private static final String PROVIDER = "provider";
    private static final String NONE = "none";

    private ProviderRenderer() {
    }

    static String listText(List<ProviderCatalog.Listed> listed) {
        StringBuilder text = new StringBuilder("Providers: " + listed.size() + NL);
        for (ProviderCatalog.Listed l : listed) {
            ProviderCatalog.Entry e = l.entry();
            text.append(NL).append(e.provider().id()).append(NL)
                    .append("  contract: ").append(e.contractVersion()).append(" (verified ").append(e.verifiedOn())
                    .append(')').append(NL)
                    .append("  rules: ").append(String.join(", ", e.ruleVersions())).append(NL)
                    .append("  destinations: ").append(e.destinations().isEmpty() ? "none (local only)"
                            : String.join(", ", e.destinations())).append(NL)
                    .append("  grouping: ").append(e.grouping()).append(NL)
                    .append("  hints: ").append(e.hints() ? "sent" : "not supported").append(", glossaries: ")
                    .append(e.glossaries() ? "supported" : "not supported").append(NL)
                    .append("  limits: ").append(e.maxItemsPerRequest()).append(" items, ")
                    .append(e.maxRequestBytes()).append(" bytes per request").append(NL);
            if (e.retention() != null) {
                text.append("  retention: ").append(e.retention().statement()).append(NL);
            }
            if (l.settingsFingerprint() != null) {
                text.append("  settings fingerprint: ").append(l.settingsFingerprint()).append(NL);
            }
        }
        return text.toString();
    }

    static String listJson(List<ProviderCatalog.Listed> listed) {
        ObjectNode root = Json.object();
        ArrayNode providers = root.putArray("providers");
        for (ProviderCatalog.Listed l : listed) {
            ProviderCatalog.Entry e = l.entry();
            ObjectNode node = providers.addObject();
            node.put("name", e.provider().id());
            node.put("contractVersion", e.contractVersion());
            node.put("verifiedOn", e.verifiedOn().toString());
            e.ruleVersions().forEach(node.putArray("ruleVersions")::add);
            e.destinations().forEach(node.putArray("destinations")::add);
            if (e.retention() != null) {
                ObjectNode retention = node.putObject("retention");
                retention.put("applicationState", e.retention().applicationState());
                retention.put("abuseMonitoringDays", e.retention().abuseMonitoringDays());
                retention.put("zeroDataRetention", e.retention().zeroDataRetention());
                retention.put("statement", e.retention().statement());
            }
            ObjectNode capabilities = node.putObject("capabilities");
            capabilities.put("grouping", e.grouping());
            capabilities.put("hints", e.hints());
            capabilities.put("glossaries", e.glossaries());
            capabilities.put("maxItemsPerRequest", e.maxItemsPerRequest());
            capabilities.put("maxRequestBytes", e.maxRequestBytes());
            node.put("settingsFingerprint", l.settingsFingerprint());
        }
        return Json.write(root);
    }

    static String previewJson(ProviderPreview preview) {
        ObjectNode root = Json.object();
        root.put("planId", preview.planId());
        root.put("planDigest", preview.planDigest());
        root.put(PROVIDER, preview.provider().id());
        root.put("contractVersion", preview.contractVersion());
        root.put("settingsFingerprint", preview.settingsFingerprint());
        root.put("externalProcessing", preview.externalProcessing().name());
        refusals(root.putArray("planProblems"), preview.planProblems());
        root.put("requestCount", preview.requests().size());
        root.put("eligibleRequests", preview.eligibleRequests());
        ArrayNode requests = root.putArray("requests");
        preview.requests().forEach(r -> requests.add(request(r)));
        ArrayNode notBuilt = root.putArray("notBuilt");
        for (ProviderPreview.NotBuilt n : preview.notBuilt()) {
            ObjectNode node = notBuilt.addObject();
            n.positions().forEach(node.putArray("positions")::add);
            node.put(REASON, n.reason());
            node.put("size", n.size());
            node.put("limit", n.limit());
        }
        root.put("itemsNotSent", preview.itemsNotSent());
        root.put("estimateNote", ReservationEstimate.LABEL);
        return Json.write(root);
    }

    static String previewJsonl(ProviderPreview preview) {
        StringBuilder lines = new StringBuilder();
        for (ProviderPreview.Request r : preview.requests()) {
            ObjectNode node = request(r);
            node.put("planId", preview.planId());
            node.put(PROVIDER, preview.provider().id());
            lines.append(Json.write(node));
        }
        return lines.toString();
    }

    private static ObjectNode request(ProviderPreview.Request r) {
        ObjectNode node = Json.object();
        node.put("requestId", r.requestId());
        node.put("items", r.items());
        node.put("texts", r.texts());
        node.put("bytes", r.bytes());
        node.put("eligible", r.eligible());
        refusals(node.putArray("refusals"), r.refusals());
        ArrayNode gaps = node.putArray("gaps");
        for (ProviderPreview.Gap g : r.gaps()) {
            ObjectNode gap = gaps.addObject();
            gap.put("key", g.key());
            gap.put("gap", g.gap());
            gap.put("count", g.count());
            g.causes().forEach(gap.putArray("causes")::add);
        }
        if (r.glossary() != null) {
            ObjectNode glossary = node.putObject("glossary");
            glossary.put("entries", r.glossary().entries());
            glossary.put("contentDigest", r.glossary().contentDigest());
            glossary.put("derivedName", r.glossary().derivedName());
            glossary.put("status", r.glossary().status());
        }
        if (r.estimate() != null) {
            ObjectNode estimate = node.putObject("reservationEstimate");
            estimate.put("amount", r.estimate().amount().text());
            estimate.put("currency", r.estimate().amount().currency());
            r.estimate().assumptions().forEach(estimate.putArray("assumptions")::add);
        }
        refusals(node.putArray("costRefusals"), r.costRefusals());
        if (r.payload() != null) {
            node.put("payload", r.payload());
        }
        return node;
    }

    private static void refusals(ArrayNode array, List<Refusal> refusals) {
        for (Refusal refusal : refusals) {
            ObjectNode node = array.addObject();
            node.put(REASON, refusal.reason().name());
            node.put(DETAIL, refusal.detail());
        }
    }

    static String previewText(ProviderPreview preview) {
        StringBuilder text = new StringBuilder("Provider preview: plan ").append(preview.planId()).append(", ")
                .append(preview.provider().id()).append(" (").append(preview.contractVersion()).append(')')
                .append(NL).append("Settings fingerprint: ").append(preview.settingsFingerprint()).append(NL)
                .append("External processing (recorded): ").append(preview.externalProcessing().name()).append(NL)
                .append("Plan problems: ").append(reasons(preview.planProblems())).append(NL)
                .append("Requests: ").append(preview.requests().size()).append(", eligible: ")
                .append(preview.eligibleRequests()).append(NL)
                .append("Items not built: ").append(preview.itemsNotSent()).append(NL);
        preview.requests().forEach(r -> requestText(text, r));
        for (ProviderPreview.NotBuilt n : preview.notBuilt()) {
            text.append("  not built: positions ").append(n.positions()).append(' ').append(n.reason()).append(NL);
        }
        text.append("Estimates are a ").append(ReservationEstimate.LABEL).append('.').append(NL);
        return text.toString();
    }

    private static void requestText(StringBuilder text, ProviderPreview.Request r) {
        text.append("  request ").append(r.requestId()).append(": ").append(r.items()).append(" items, ")
                .append(r.texts()).append(" texts, ").append(r.bytes()).append(" bytes, ")
                .append(r.eligible() ? "eligible" : "not eligible (" + reasons(r.refusals()) + ")").append(", cost ")
                .append(r.estimate() != null ? r.estimate().amount().text() + " " + r.estimate().amount().currency()
                        : reasons(r.costRefusals()))
                .append(NL);
        for (ProviderPreview.Gap g : r.gaps()) {
            text.append("    gap ").append(g.key()).append(' ').append(g.gap()).append(' ').append(g.count())
                    .append(NL);
        }
        if (r.glossary() != null) {
            text.append("    glossary ").append(r.glossary().status()).append(": ").append(r.glossary().entries())
                    .append(" entries, ").append(r.glossary().derivedName()).append(NL);
        }
        if (r.payload() != null) {
            text.append("    payload: ").append(r.payload()).append(NL);
        }
    }

    private static String reasons(List<Refusal> refusals) {
        return refusals.isEmpty() ? NONE : refusals.stream().map(r -> r.detail() == null ? r.reason().name()
                : r.reason().name() + " " + r.detail()).distinct().collect(Collectors.joining(", "));
    }
}
