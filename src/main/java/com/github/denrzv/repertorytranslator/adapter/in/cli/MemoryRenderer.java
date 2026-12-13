package com.github.denrzv.repertorytranslator.adapter.in.cli;

import com.github.denrzv.repertorytranslator.application.interchange.ExportResult;
import com.github.denrzv.repertorytranslator.application.interchange.ImportMemoryResult;
import com.github.denrzv.repertorytranslator.application.memory.BuildResult;
import com.github.denrzv.repertorytranslator.application.memory.DecisionResult;
import com.github.denrzv.repertorytranslator.application.memory.LookupReport;
import com.github.denrzv.repertorytranslator.application.memory.LookupRow;
import com.github.denrzv.repertorytranslator.application.memory.PolicyVersion;
import com.github.denrzv.repertorytranslator.application.memory.StatusReport;
import com.github.denrzv.repertorytranslator.domain.memory.MatchForm;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResolver;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResult;
import com.github.denrzv.repertorytranslator.domain.memory.MatchText;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Renders memory command results as text or JSON with stable field names. Text output prints counts only. */
final class MemoryRenderer {

    static final String LOOKUP_NOTICE = "A reuse decision describes evidence and context agreement only; it is not a"
            + " human review or an accuracy judgment.";
    static final String EXPORT_NOTICE = "The bundle is a local transfer file; it must not be redistributed for"
            + " entries whose redistribution right is not PERMITTED.";
    static final String IMPORT_NOTICE = "The bundle digest checks integrity only, not authenticity; rights claimed by"
            + " records without a local snapshot are trusted as supplied.";
    private static final String NL = System.lineSeparator();
    private static final String REVISION = "revision";
    private static final String SNAPSHOT = "snapshot";
    private static final String DECISION = "decision";
    private static final String NOTICE = "notice";
    private static final String DATASET = "dataset";
    private static final String REASON = "reason";
    private static final String MEMORY_REVISION = "Memory revision: ";

    private MemoryRenderer() {
    }

    static String json(BuildResult result) {
        ObjectNode node = Json.object();
        node.put(SNAPSHOT, result.snapshot().toString());
        node.put(REVISION, result.revision());
        node.put("published", result.published());
        node.put("scope", result.scope());
        node.put("evidenceRule", result.rule());
        node.put("added", result.counts().added());
        node.put("present", result.counts().present());
        node.put("reassessed", result.counts().reassessed());
        node.put("skipped", result.counts().skipped());
        node.put("invalidated", result.counts().invalidated());
        node.set("flagged", names(result.counts().flagged()));
        node.set("byUpstreamClass", names(result.counts().byClass()));
        return Json.write(node);
    }

    static String text(BuildResult result) {
        return "Snapshot: " + result.snapshot() + NL + MEMORY_REVISION + result.revision()
                + (result.published() ? " (published)" : " (unchanged)") + NL
                + "Scope: " + result.scope() + ", evidence rule " + result.rule() + NL
                + "Evidence added: " + result.counts().added() + ", already present: " + result.counts().present()
                + ", reassessed: " + result.counts().reassessed() + ", skipped labels: "
                + result.counts().skipped() + ", invalidated: " + result.counts().invalidated() + NL
                + "Flagged by reason: " + result.counts().flagged() + NL
                + "By upstream class: " + result.counts().byClass() + NL;
    }

    static String json(LookupReport report) {
        ObjectNode node = Json.object();
        node.put(NOTICE, LOOKUP_NOTICE);
        node.set(SNAPSHOT, Json.snapshot(report.snapshot()));
        node.put(REVISION, report.revision());
        versions(node);
        node.put("scope", report.scope());
        node.put("rows", report.rows());
        node.put("selected", report.selected());
        node.set("byDecision", names(report.byDecision()));
        node.set("byTier", Json.counts(report.byTier()));
        node.set("policies", integers(report.policies()));
        return Json.write(node);
    }

    static String text(LookupReport report) {
        return LOOKUP_NOTICE + NL + "Snapshot: " + report.snapshot().ref() + NL + MEMORY_REVISION
                + report.revision() + " (" + MatchText.VERSION + ", " + MatchResolver.AGREEMENT_RULE + ", "
                + UpstreamClass.VERSION + ")" + NL + "Scope: " + report.scope() + ", rows: " + report.rows()
                + ", selected: " + report.selected() + NL + "By decision: " + report.byDecision() + NL
                + "By tier: " + report.byTier() + NL + "Policy versions applied: " + report.policies() + NL;
    }

    static String jsonLine(LookupRow row) {
        ObjectNode node = Json.object();
        node.put(SNAPSHOT, row.snapshotRef());
        node.put(REVISION, row.revision());
        versions(node);
        node.put("rowKey", row.rowKey());
        switch (row.nativeId()) {
            case TypedValue.Null ignored -> node.putNull("nativeId");
            case TypedValue.Int(long number) -> node.put("nativeId", number);
            case TypedValue.Text(String text) -> node.put("nativeId", text);
        }
        node.put("sourceText", row.sourceText());
        strings(node.putArray("quarantineReasons"), row.quarantineReasons());
        result(node, row.result());
        node.set("policies", integers(row.policies()));
        node.set("cappingPolicies", integers(row.cappingPolicies()));
        return Json.MAPPER.writeValueAsString(node) + NL;
    }

    private static void result(ObjectNode node, MatchResult result) {
        node.put(DECISION, result.decision().name());
        node.put("tier", result.tier() == null ? null : result.tier().name());
        ArrayNode forms = node.putArray("forms");
        for (MatchForm form : result.forms()) {
            ObjectNode f = forms.addObject();
            f.put("text", form.text());
            f.put("support", form.support());
            f.set("supportByClass", integers(form.supportByClass()));
            strings(f.putArray("evidenceIds"), form.evidenceIds());
            strings(f.putArray("sourceDatasets"), form.sourceDatasets());
        }
        node.put("excluded", result.excluded());
        node.put("cappedByPolicy", result.cappedByPolicy());
        strings(node.putArray("dependencies"), result.dependencies());
    }

    static String json(StatusReport report) {
        ObjectNode node = Json.object();
        node.put(REVISION, report.revision());
        node.put("evidence", report.evidence());
        node.set("byOrigin", Json.counts(report.byOrigin()));
        node.set("byDataset", Json.counts(report.byDataset()));
        node.set("byScope", Json.counts(report.byScope()));
        node.set("byStatus", Json.counts(report.byStatus()));
        node.set("byFlag", Json.counts(report.byFlag()));
        node.set("byUpstreamClass", Json.counts(report.byClass()));
        node.set("policies", integers(report.policies()));
        return Json.write(node);
    }

    static String text(StatusReport report) {
        return MEMORY_REVISION + report.revision() + NL + "Evidence: " + report.evidence() + NL
                + "By origin: " + report.byOrigin() + NL + "By source dataset: " + report.byDataset() + NL
                + "By reuse scope: " + report.byScope() + NL + "By status: " + report.byStatus() + NL
                + "By flag reason: " + report.byFlag() + NL + "By upstream class: " + report.byClass() + NL
                + "Policy versions: " + report.policies() + NL;
    }

    static String json(DecisionResult result) {
        ObjectNode node = Json.object();
        node.put("evidenceId", result.evidenceId());
        node.put("kind", result.kind().name());
        node.put(REASON, result.reason());
        node.put("preview", result.preview());
        node.put(REVISION, result.revision());
        node.put("statusBefore", result.before().name());
        node.put("statusAfter", result.after().name());
        ArrayNode affected = node.putArray("affectedRows");
        for (DecisionResult.AffectedRow row : result.affected()) {
            ObjectNode r = affected.addObject();
            r.put(SNAPSHOT, row.snapshotRef());
            r.put("rowKey", row.rowKey());
            r.put("decisionBefore", row.before().decision().name());
            r.put("decisionAfter", row.after().decision().name());
        }
        return Json.write(node);
    }

    static String text(DecisionResult result) {
        return (result.preview() ? "Preview (nothing recorded): " : "Recorded: ") + result.kind() + " of evidence "
                + result.evidenceId() + NL + "Status: " + result.before() + " -> " + result.after() + NL
                + MEMORY_REVISION + result.revision() + NL + "Affected rows: " + result.affected().size() + NL;
    }

    static ObjectNode policy(PolicyVersion version) {
        ObjectNode node = Json.object();
        node.put(DATASET, version.dataset().value());
        node.put("version", version.version());
        node.put(REVISION, version.revision());
        ObjectNode caps = node.putObject("caps");
        for (UpstreamClass upstreamClass : UpstreamClass.values()) {
            caps.put(upstreamClass.name(), version.policy().cap(upstreamClass).name());
        }
        node.put(REASON, version.reason());
        node.put("createdAt", version.createdAt());
        return node;
    }

    static String json(PolicyVersion version) {
        return Json.write(policy(version));
    }

    static String json(List<PolicyVersion> versions) {
        ObjectNode node = Json.object();
        ArrayNode policies = node.putArray("policies");
        versions.forEach(v -> policies.add(policy(v)));
        return Json.write(node);
    }

    static String text(PolicyVersion version) {
        StringBuilder text = new StringBuilder().append(version.dataset().value()).append(" policy version ")
                .append(version.version()).append(" (memory revision ").append(version.revision()).append("): ");
        for (UpstreamClass upstreamClass : UpstreamClass.values()) {
            text.append(upstreamClass.name()).append('=').append(version.policy().cap(upstreamClass)).append(' ');
        }
        return text.toString().stripTrailing() + NL;
    }

    static String text(List<PolicyVersion> versions) {
        if (versions.isEmpty()) {
            return "No evidence policies; the default caps apply." + NL;
        }
        StringBuilder text = new StringBuilder();
        versions.forEach(v -> text.append(text(v)));
        return text.toString();
    }

    static String json(ExportResult result) {
        ObjectNode node = Json.object();
        node.put("output", result.output().toString());
        node.put(REVISION, result.revision());
        node.put("exported", result.exported());
        node.put("excludedByScope", result.excludedByScope());
        node.put("invalidated", result.invalidated());
        node.put("notRedistributable", result.notRedistributable());
        node.put("sha256", result.sha256());
        node.put(NOTICE, EXPORT_NOTICE);
        return Json.write(node);
    }

    static String text(ExportResult result) {
        return "Exported " + result.exported() + " evidence entries of memory revision " + result.revision()
                + " to " + result.output() + NL + "Excluded by scope: " + result.excludedByScope()
                + ", invalidated: " + result.invalidated() + NL
                + "Not permitted for redistribution: " + result.notRedistributable() + NL + EXPORT_NOTICE + NL;
    }

    static String json(ImportMemoryResult result) {
        ObjectNode node = Json.object();
        node.put(REVISION, result.revision());
        node.put("published", result.published());
        node.put("bundleSha256", result.bundleSha256());
        node.put("records", result.records());
        node.put("added", result.added());
        node.put("present", result.present());
        node.put("differingHistory", result.differingHistory());
        node.put("excludedByScope", result.excludedByScope());
        node.put("unverifiedProvenance", result.unverifiedProvenance());
        node.put(NOTICE, IMPORT_NOTICE);
        return Json.write(node);
    }

    static String text(ImportMemoryResult result) {
        return "Bundle records: " + result.records() + ", added: " + result.added() + ", already present: "
                + result.present() + " (with a differing decision history: " + result.differingHistory() + ")"
                + NL + "Excluded by scope: " + result.excludedByScope() + ", unverified provenance: "
                + result.unverifiedProvenance() + NL + MEMORY_REVISION + result.revision()
                + (result.published() ? " (published)" : " (unchanged)") + NL + IMPORT_NOTICE + NL;
    }

    private static void versions(ObjectNode node) {
        node.put("keyVersion", MatchText.VERSION);
        node.put("agreementVersion", MatchResolver.AGREEMENT_RULE);
        node.put("upstreamVersion", UpstreamClass.VERSION);
    }

    static ObjectNode names(Map<? extends Enum<?>, ? extends Number> counts) {
        ObjectNode node = Json.object();
        Map<String, Long> byName = new java.util.TreeMap<>();
        counts.forEach((key, value) -> byName.put(key.name(), value.longValue()));
        byName.forEach(node::put);
        return node;
    }

    static ObjectNode integers(Map<?, Integer> values) {
        ObjectNode node = Json.object();
        new java.util.TreeMap<>(values.entrySet().stream().collect(java.util.stream.Collectors.toMap(
                e -> String.valueOf(e.getKey()), Map.Entry::getValue))).forEach(node::put);
        return node;
    }

    static void strings(ArrayNode array, Collection<String> values) {
        values.forEach(array::add);
    }
}
